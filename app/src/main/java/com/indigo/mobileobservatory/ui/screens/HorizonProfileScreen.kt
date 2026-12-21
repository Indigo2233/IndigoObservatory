package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.horizon.HorizonDomainBridge
import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.horizon.HorizonSource
import com.indigo.mobileobservatory.horizon.HorizonSummary
import com.indigo.mobileobservatory.pointing.PhoneBrightStarCatalog
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import io.github.cosinekitty.astronomy.Aberration
import io.github.cosinekitty.astronomy.Body
import io.github.cosinekitty.astronomy.EquatorEpoch
import io.github.cosinekitty.astronomy.Observer
import io.github.cosinekitty.astronomy.Time
import io.github.cosinekitty.astronomy.equator
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps a newly created manual profile in edit mode, while external active-profile
 * changes and later repository updates still cancel an existing edit.
 */
internal class HorizonProfileEditSession {
    private var pendingManualProfileId: String? = null

    fun beginManualProfileCreation(profileId: String) {
        pendingManualProfileId = profileId
    }

    fun onActiveProfileChanged(profileId: String?): Boolean {
        val keepEditing = profileId != null && pendingManualProfileId == profileId
        pendingManualProfileId = null
        return keepEditing
    }

    fun cancelPendingManualCreation() {
        pendingManualProfileId = null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HorizonProfileScreen(
    onBack: () -> Unit,
    observerSite: ObserverSite? = null,
    repository: HorizonProfileRepository? = null,
    initialOpenScanner: Boolean = false,
    onOpenScanner: (() -> Unit)? = null,
    onActiveProfileChanged: (HorizonProfile?) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember(context, repository) { repository ?: HorizonProfileRepository.shared(context) }
    val resolvedSite = remember(context, observerSite) {
        observerSite ?: PhoneSiteProvider.savedSite(context)?.site
    }

    val profiles by repo.profiles.collectAsState()
    val activeProfile by repo.activeProfile.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showEmbeddedScanner by rememberSaveable { mutableStateOf(initialOpenScanner && onOpenScanner == null) }
    var editingActiveRidge by remember { mutableStateOf(false) }
    val editSession = remember { HorizonProfileEditSession() }
    var editPoints by remember { mutableStateOf<List<HorizonPoint>>(emptyList()) }
    var activeSummary by remember { mutableStateOf<HorizonSummary?>(null) }
    var displayPoints by remember { mutableStateOf<List<HorizonPoint>>(emptyList()) }

    var showCalibrateDialog by remember { mutableStateOf(false) }
    var renamingProfile by remember { mutableStateOf<HorizonProfile?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingProfile by remember { mutableStateOf<HorizonProfile?>(null) }
    var pendingExportProfile by remember { mutableStateOf<HorizonProfile?>(null) }

    val defaultManualName = stringResource(R.string.horizon_default_manual_name)

    LaunchedEffect(activeProfile) {
        if (!editSession.onActiveProfileChanged(activeProfile?.id)) {
            editingActiveRidge = false
        }
        val current = activeProfile
        if (current == null || current.points.isEmpty()) {
            displayPoints = emptyList()
            activeSummary = null
        } else {
            val sampled = withContext(Dispatchers.Default) {
                runCatching { HorizonDomainBridge.sampleUniform(current.points, 2.0) }
                    .getOrDefault(current.points)
            }
            val summary = withContext(Dispatchers.Default) {
                runCatching { HorizonDomainBridge.summarizeProfile(current.points) }.getOrNull()
            }
            displayPoints = sampled
            activeSummary = summary
        }
    }

    LaunchedEffect(editingActiveRidge, editPoints) {
        if (editingActiveRidge && editPoints.isNotEmpty()) {
            activeSummary = withContext(Dispatchers.Default) {
                runCatching { HorizonDomainBridge.summarizeProfile(editPoints) }.getOrNull()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        ?: error("Unable to open selected file")
                    val fallbackName = queryDisplayName(context, uri)
                        ?.substringBeforeLast('.')
                        ?.trim()
                        ?.ifEmpty { null }
                        ?: defaultManualName
                    repo.importHrz(
                        text = text,
                        fallbackName = fallbackName,
                        latitudeDeg = resolvedSite?.latitudeDeg,
                        longitudeDeg = resolvedSite?.longitudeDeg,
                        activate = true
                    )
                }
            }
            result.onSuccess { (saved, warnings) ->
                onActiveProfileChanged(saved)
                val baseMsg = context.getString(R.string.horizon_import_success, saved.name, saved.points.size)
                val fullMsg = if (warnings.isNotEmpty()) "$baseMsg (${warnings.first()})" else baseMsg
                snackbarHostState.showSnackbar(fullMsg)
            }.onFailure { err ->
                snackbarHostState.showSnackbar(
                    context.getString(R.string.horizon_import_failed, err.message ?: "invalid file")
                )
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        val profile = pendingExportProfile
        pendingExportProfile = null
        if (uri == null || profile == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val hrzText = repo.exportHrz(profile)
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(hrzText)
                    } ?: error("Unable to write output file")
                }
            }
            result.onSuccess {
                snackbarHostState.showSnackbar(context.getString(R.string.horizon_export_success, profile.name))
            }.onFailure { err ->
                snackbarHostState.showSnackbar(
                    context.getString(R.string.horizon_export_failed, err.message ?: "I/O error")
                )
            }
        }
    }

    if (showEmbeddedScanner) {
        ArHorizonScannerScreen(
            onBack = { showEmbeddedScanner = false },
            onSaved = { saved ->
                showEmbeddedScanner = false
                onActiveProfileChanged(saved)
            },
            observerSite = resolvedSite,
            repository = repo
        )
        return
    }

    BackHandler(enabled = true) {
        if (editingActiveRidge) {
            editingActiveRidge = false
        } else {
            onBack()
        }
    }

    fun launchScanner() {
        if (onOpenScanner != null) {
            onOpenScanner()
        } else {
            showEmbeddedScanner = true
        }
    }

    fun startExport(profile: HorizonProfile) {
        pendingExportProfile = profile
        val cleanName = profile.name
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifEmpty { "horizon" }
        exportLauncher.launch("$cleanName.hrz")
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.horizon_profiles_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.horizon_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { importLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) }
                    ) {
                        Icon(
                            Icons.Default.FileUpload,
                            contentDescription = stringResource(R.string.horizon_import_hrz)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Quick actions row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = ::launchScanner,
                    modifier = Modifier.testTag("horizon-scan-button")
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.horizon_scan_action))
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                    modifier = Modifier.testTag("horizon-import-button")
                ) {
                    Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_import_hrz))
                }
                OutlinedButton(
                    onClick = {
                        val flat = List(180) { i -> HorizonPoint(i * 2.0, 10.0) }
                        val newProfileId = UUID.randomUUID().toString()
                        editSession.beginManualProfileCreation(newProfileId)
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                runCatching {
                                    repo.saveProfile(
                                        HorizonProfile(
                                            id = newProfileId,
                                            name = defaultManualName,
                                            points = flat,
                                            source = HorizonSource.MANUAL,
                                            latitudeDeg = resolvedSite?.latitudeDeg,
                                            longitudeDeg = resolvedSite?.longitudeDeg,
                                            northCalibrated = true
                                        ),
                                        activate = true
                                    )
                                }
                            }
                            val created = saved.getOrElse { failure ->
                                editSession.cancelPendingManualCreation()
                                throw failure
                            }
                            if (repo.activeProfile()?.id == created.id) {
                                editPoints = flat
                                editingActiveRidge = true
                            }
                            onActiveProfileChanged(created)
                        }
                    }
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_new_manual))
                }
            }

            // Active profile card
            val current = activeProfile
            if (current == null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Landscape,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = stringResource(R.string.horizon_empty_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = stringResource(R.string.horizon_empty_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("horizon-active-card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = current.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    HorizonBadge(
                                        text = stringResource(R.string.horizon_active_badge),
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    HorizonBadge(
                                        text = sourceLabel(current.source),
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    HorizonBadge(
                                        text = stringResource(
                                            if (current.northCalibrated) R.string.horizon_north_calibrated
                                            else R.string.horizon_north_compass
                                        ),
                                        containerColor = if (current.northCalibrated) {
                                            Color(0xFF143D2C)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        contentColor = if (current.northCalibrated) {
                                            Color(0xFF7BE8B4)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }

                        if (editingActiveRidge) {
                            Text(
                                text = stringResource(R.string.horizon_edit_ridge_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        HorizonPanoramaChart(
                            points = if (editingActiveRidge) editPoints else displayPoints,
                            editable = editingActiveRidge,
                            onEditSegment = { azStart, altStart, azEnd, altEnd ->
                                editPoints = applyPanoramaEditSegment(editPoints, azStart, altStart, azEnd, altEnd)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .testTag("horizon-panorama-chart")
                        )

                        activeSummary?.let { summary ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HorizonMetricBox(
                                    label = stringResource(R.string.horizon_metric_clear_sky),
                                    value = "${(summary.skyClearFraction * 100.0).roundToInt()}%",
                                    modifier = Modifier.weight(1f)
                                )
                                HorizonMetricBox(
                                    label = stringResource(R.string.horizon_metric_mean_alt),
                                    value = "${summary.meanAltitudeDeg.roundToInt()}°",
                                    modifier = Modifier.weight(1f)
                                )
                                HorizonMetricBox(
                                    label = stringResource(R.string.horizon_metric_max_alt),
                                    value = "${summary.maxAltitudeDeg.roundToInt()}°",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    stringResource(R.string.horizon_quadrant_n, summary.quadrants.northDeg.roundToInt()),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    stringResource(R.string.horizon_quadrant_e, summary.quadrants.eastDeg.roundToInt()),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    stringResource(R.string.horizon_quadrant_s, summary.quadrants.southDeg.roundToInt()),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    stringResource(R.string.horizon_quadrant_w, summary.quadrants.westDeg.roundToInt()),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (editingActiveRidge) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val updatedPoints = editPoints
                                        scope.launch {
                                            val updated = withContext(Dispatchers.IO) {
                                                repo.updatePoints(current.id, updatedPoints)
                                            }
                                            editingActiveRidge = false
                                            onActiveProfileChanged(updated)
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_save_edits))
                                }
                                OutlinedButton(
                                    onClick = { editingActiveRidge = false },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_cancel))
                                }
                            }
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        editPoints = displayPoints.ifEmpty {
                                            List(180) { i -> HorizonPoint(i * 2.0, 0.0) }
                                        }
                                        editingActiveRidge = true
                                    }
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_edit_ridge))
                                }
                                FilledTonalButton(onClick = { showCalibrateDialog = true }) {
                                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_calibrate_north))
                                }
                                OutlinedButton(onClick = { startExport(current) }) {
                                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_export_hrz))
                                }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { repo.setActiveProfile(null) }
                                            onActiveProfileChanged(null)
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.horizon_disable_active))
                                }
                            }
                        }
                    }
                }
            }

            // Saved profiles list
            if (profiles.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.horizon_saved_profiles),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        profiles.forEachIndexed { index, profile ->
                            val isActive = profile.id == activeProfile?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        editSession.cancelPendingManualCreation()
                                        editingActiveRidge = false
                                        scope.launch {
                                            val activated = withContext(Dispatchers.IO) {
                                                repo.setActiveProfile(profile.id)
                                            }
                                            onActiveProfileChanged(activated)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isActive) {
                                        Icons.Outlined.CheckCircle
                                    } else {
                                        Icons.Outlined.RadioButtonUnchecked
                                    },
                                    contentDescription = null,
                                    tint = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${sourceLabel(profile.source)} · ${
                                            stringResource(R.string.horizon_points_count, profile.points.size)
                                        }",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        renamingProfile = profile
                                        renameText = profile.name
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = stringResource(R.string.horizon_rename),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(onClick = { startExport(profile) }) {
                                    Icon(
                                        Icons.Default.FileDownload,
                                        contentDescription = stringResource(R.string.horizon_export_hrz),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(onClick = { deletingProfile = profile }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.horizon_delete),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            if (index < profiles.lastIndex) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 14.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // Calibrate true north dialog
    val calibratable = activeProfile
    if (showCalibrateDialog && calibratable != null) {
        var markerAzDeg by remember(calibratable.id) { mutableDoubleStateOf(180.0) }
        AlertDialog(
            onDismissRequest = { showCalibrateDialog = false },
            title = { Text(stringResource(R.string.horizon_calibrate_north)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizonPanoramaChart(
                        points = displayPoints,
                        anchorAzimuthDeg = markerAzDeg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                    )
                    TrueNorthCalibrationSection(
                        observerSite = resolvedSite,
                        includeCompassMode = false,
                        anchorObservedAzimuthDeg = markerAzDeg,
                        onAnchorObservedAzimuthChange = { markerAzDeg = it },
                        onApplyCalibration = { currentAz, trueAz ->
                            scope.launch {
                                val res = withContext(Dispatchers.Default) {
                                    runCatching {
                                        HorizonDomainBridge.calibrateNorth(calibratable.points, currentAz, trueAz)
                                    }
                                }
                                res.onSuccess { calibrated ->
                                    val updated = withContext(Dispatchers.IO) {
                                        repo.updatePoints(
                                            id = calibratable.id,
                                            points = calibrated.points,
                                            northCalibrated = true
                                        )
                                    }
                                    showCalibrateDialog = false
                                    onActiveProfileChanged(updated)
                                    snackbarHostState.showSnackbar(
                                        context.getString(R.string.horizon_north_applied, calibrated.deltaDeg)
                                    )
                                }
                            }
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showCalibrateDialog = false }) {
                    Text(stringResource(R.string.horizon_cancel))
                }
            }
        )
    }

    // Rename dialog
    val toRename = renamingProfile
    if (toRename != null) {
        AlertDialog(
            onDismissRequest = { renamingProfile = null },
            title = { Text(stringResource(R.string.horizon_rename)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text(stringResource(R.string.horizon_profile_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = renameText.trim()
                        renamingProfile = null
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                repo.renameProfile(toRename.id, trimmed)
                            }
                            if (updated?.id == activeProfile?.id) {
                                onActiveProfileChanged(updated)
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.horizon_save_edits))
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingProfile = null }) {
                    Text(stringResource(R.string.horizon_cancel))
                }
            }
        )
    }

    // Delete confirmation dialog
    val toDelete = deletingProfile
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            title = { Text(stringResource(R.string.horizon_delete_confirm_title)) },
            text = { Text(stringResource(R.string.horizon_delete_confirm_body, toDelete.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val wasActive = toDelete.id == activeProfile?.id
                        deletingProfile = null
                        scope.launch {
                            withContext(Dispatchers.IO) { repo.deleteProfile(toDelete.id) }
                            if (wasActive) onActiveProfileChanged(null)
                        }
                    }
                ) {
                    Text(stringResource(R.string.horizon_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProfile = null }) {
                    Text(stringResource(R.string.horizon_cancel))
                }
            }
        )
    }
}

@Composable
private fun sourceLabel(source: HorizonSource): String = when (source) {
    HorizonSource.AR_SCAN -> stringResource(R.string.horizon_source_ar_scan)
    HorizonSource.IMPORTED_HRZ -> stringResource(R.string.horizon_source_imported)
    HorizonSource.MANUAL -> stringResource(R.string.horizon_source_manual)
}

@Composable
private fun HorizonBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun HorizonMetricBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal data class HorizonCelestialAnchor(
    val label: String,
    val azimuthDeg: Double,
    val altitudeDeg: Double
)

internal enum class HorizonNorthMode {
    COMPASS,
    CELESTIAL,
    BEARING
}

internal suspend fun loadCelestialAnchors(
    context: Context,
    site: ObserverSite?,
    sunLabel: String,
    moonLabel: String
): List<HorizonCelestialAnchor> = withContext(Dispatchers.Default) {
    if (site == null) return@withContext emptyList()
    val now = Instant.now()
    val anchors = mutableListOf<HorizonCelestialAnchor>()

    runCatching {
        val time = Time.fromMillisecondsSince1970(now.toEpochMilli())
        val observer = Observer(site.latitudeDeg, site.longitudeDeg, site.elevationMeters)
        val sunEq = equator(Body.Sun, time, observer, EquatorEpoch.J2000, Aberration.None)
        val sunTopocentric = CoordinateTransform.j2000ToTopocentric(
            EquatorialCoordinates(sunEq.ra * 15.0, sunEq.dec),
            now,
            site,
            null
        )
        if (sunTopocentric.altitudeDeg >= 5.0) {
            anchors += HorizonCelestialAnchor(
                label = sunLabel,
                azimuthDeg = sunTopocentric.azimuthDeg,
                altitudeDeg = sunTopocentric.altitudeDeg
            )
        }
    }

    runCatching {
        val moonEq = PushSolarBody.Moon.position(now, site)
        val moonTopocentric = CoordinateTransform.j2000ToTopocentric(moonEq, now, site, null)
        if (moonTopocentric.altitudeDeg >= 5.0) {
            anchors += HorizonCelestialAnchor(
                label = moonLabel,
                azimuthDeg = moonTopocentric.azimuthDeg,
                altitudeDeg = moonTopocentric.altitudeDeg
            )
        }
    }

    runCatching {
        val brightStars = PhoneBrightStarCatalog.load(context).stars
            .filter { !it.name.isNullOrBlank() && it.magnitude <= 2.2 }
            .sortedBy { it.magnitude }
        if (brightStars.isNotEmpty()) {
            val projected = CoordinateTransform.projectField(
                brightStars.map { EquatorialCoordinates(it.raDeg, it.decDeg) },
                now,
                site
            )
            brightStars.zip(projected)
                .filter { (_, pos) -> pos.altitudeDeg >= 5.0 }
                .take(8)
                .forEach { (star, pos) ->
                    anchors += HorizonCelestialAnchor(
                        label = star.name ?: "HIP ${star.hip}",
                        azimuthDeg = pos.azimuthDeg,
                        altitudeDeg = pos.altitudeDeg
                    )
                }
        }
    }

    anchors
}

@Composable
internal fun TrueNorthCalibrationSection(
    observerSite: ObserverSite?,
    includeCompassMode: Boolean,
    anchorObservedAzimuthDeg: Double,
    onAnchorObservedAzimuthChange: (Double) -> Unit,
    onApplyCalibration: (anchorCurrentAzimuthDeg: Double, anchorTrueAzimuthDeg: Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sunLabel = stringResource(R.string.horizon_sun_label)
    val moonLabel = stringResource(R.string.horizon_moon_label)

    var mode by remember(includeCompassMode) {
        mutableStateOf(if (includeCompassMode) HorizonNorthMode.COMPASS else HorizonNorthMode.CELESTIAL)
    }
    var anchors by remember(observerSite) { mutableStateOf<List<HorizonCelestialAnchor>>(emptyList()) }
    var selectedAnchorIndex by remember { mutableStateOf(0) }
    var bearingInput by remember { mutableStateOf("0") }

    LaunchedEffect(observerSite, mode) {
        if (mode == HorizonNorthMode.CELESTIAL && observerSite != null && anchors.isEmpty()) {
            anchors = loadCelestialAnchors(context, observerSite, sunLabel, moonLabel)
            selectedAnchorIndex = 0
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (includeCompassMode) {
                FilterChip(
                    selected = mode == HorizonNorthMode.COMPASS,
                    onClick = { mode = HorizonNorthMode.COMPASS },
                    label = { Text(stringResource(R.string.horizon_north_mode_compass)) }
                )
            }
            FilterChip(
                selected = mode == HorizonNorthMode.CELESTIAL,
                onClick = { mode = HorizonNorthMode.CELESTIAL },
                label = { Text(stringResource(R.string.horizon_north_mode_celestial)) }
            )
            FilterChip(
                selected = mode == HorizonNorthMode.BEARING,
                onClick = { mode = HorizonNorthMode.BEARING },
                label = { Text(stringResource(R.string.horizon_north_mode_bearing)) }
            )
        }

        when (mode) {
            HorizonNorthMode.COMPASS -> Unit

            HorizonNorthMode.CELESTIAL -> {
                if (observerSite == null) {
                    Text(
                        text = stringResource(R.string.horizon_north_site_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (anchors.isEmpty()) {
                    Text(
                        text = stringResource(R.string.horizon_north_no_celestial),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        anchors.forEachIndexed { idx, anchor ->
                            FilterChip(
                                selected = idx == selectedAnchorIndex,
                                onClick = { selectedAnchorIndex = idx },
                                label = {
                                    Text(
                                        String.format(
                                            Locale.US,
                                            "%s (Az %.0f° Alt %.0f°)",
                                            anchor.label,
                                            anchor.azimuthDeg,
                                            anchor.altitudeDeg
                                        )
                                    )
                                }
                            )
                        }
                    }

                    Text(
                        text = stringResource(
                            R.string.horizon_north_anchor_observed,
                            anchorObservedAzimuthDeg.roundToInt()
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = anchorObservedAzimuthDeg.toFloat().coerceIn(0f, 359f),
                        onValueChange = { onAnchorObservedAzimuthChange(it.toDouble()) },
                        valueRange = 0f..359f
                    )
                    val chosen = anchors.getOrNull(selectedAnchorIndex)
                    if (chosen != null) {
                        FilledTonalButton(
                            onClick = { onApplyCalibration(anchorObservedAzimuthDeg, chosen.azimuthDeg) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.horizon_north_apply))
                        }
                    }
                }
            }

            HorizonNorthMode.BEARING -> {
                Text(
                    text = stringResource(
                        R.string.horizon_north_anchor_observed,
                        anchorObservedAzimuthDeg.roundToInt()
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = anchorObservedAzimuthDeg.toFloat().coerceIn(0f, 359f),
                    onValueChange = { onAnchorObservedAzimuthChange(it.toDouble()) },
                    valueRange = 0f..359f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("N 0°" to "0", "E 90°" to "90", "S 180°" to "180", "W 270°" to "270").forEach { (label, deg) ->
                        FilterChip(
                            selected = bearingInput == deg,
                            onClick = { bearingInput = deg },
                            label = { Text(label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = bearingInput,
                    onValueChange = { bearingInput = it },
                    label = { Text(stringResource(R.string.horizon_north_true_bearing_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val parsedBearing = bearingInput.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                FilledTonalButton(
                    enabled = parsedBearing != null,
                    onClick = {
                        parsedBearing?.let { trueBearing ->
                            onApplyCalibration(anchorObservedAzimuthDeg, trueBearing)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_north_apply))
                }
            }
        }
    }
}

@Composable
internal fun HorizonPanoramaChart(
    points: List<HorizonPoint>,
    modifier: Modifier = Modifier,
    editable: Boolean = false,
    anchorAzimuthDeg: Double? = null,
    onEditSegment: ((azStart: Double, altStart: Double, azEnd: Double, altEnd: Double) -> Unit)? = null
) {
    val sorted = remember(points) { points.sortedBy { it.azimuthDeg } }
    var lastDragPos by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    val borderColor = if (editable) MaterialTheme.colorScheme.primary else Color(0xFF284261)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0A1424))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(
                    if (editable && onEditSegment != null) {
                        Modifier
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val az = ((offset.x / size.width.coerceAtLeast(1)) * 360.0).coerceIn(0.0, 359.9)
                                    val alt = ((1.0 - offset.y / size.height.coerceAtLeast(1)) * 90.0).coerceIn(0.0, 89.0)
                                    onEditSegment(az, alt, az, alt)
                                }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        val az = ((offset.x / size.width.coerceAtLeast(1)) * 360.0).coerceIn(0.0, 359.9)
                                        val alt = ((1.0 - offset.y / size.height.coerceAtLeast(1)) * 90.0).coerceIn(0.0, 89.0)
                                        lastDragPos = az to alt
                                        onEditSegment(az, alt, az, alt)
                                    },
                                    onDragEnd = { lastDragPos = null },
                                    onDragCancel = { lastDragPos = null }
                                ) { change, _ ->
                                    change.consume()
                                    val pos = change.position
                                    val az = ((pos.x / size.width.coerceAtLeast(1)) * 360.0).coerceIn(0.0, 359.9)
                                    val alt = ((1.0 - pos.y / size.height.coerceAtLeast(1)) * 90.0).coerceIn(0.0, 89.0)
                                    val prev = lastDragPos ?: (az to alt)
                                    onEditSegment(prev.first, prev.second, az, alt)
                                    lastDragPos = az to alt
                                }
                            }
                    } else {
                        Modifier
                    }
                )
        ) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val gridColor = Color.White.copy(alpha = 0.10f)
            // Altitude lines at 30° and 60°
            listOf(30.0, 60.0).forEach { alt ->
                val y = (1.0 - alt / 90.0).toFloat() * h
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            // Cardinal lines at E (90°), S (180°), W (270°)
            listOf(90.0, 180.0, 270.0).forEach { az ->
                val x = (az / 360.0).toFloat() * w
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            }

            if (sorted.size >= 2) {
                val fillPath = Path()
                val strokePath = Path()
                sorted.forEachIndexed { idx, pt ->
                    val x = (pt.azimuthDeg.coerceIn(0.0, 360.0) / 360.0).toFloat() * w
                    val y = (1.0 - pt.altitudeDeg.coerceIn(0.0, 90.0) / 90.0).toFloat() * h
                    if (idx == 0) {
                        fillPath.moveTo(0f, h)
                        fillPath.lineTo(x, y)
                        strokePath.moveTo(x, y)
                    } else {
                        fillPath.lineTo(x, y)
                        strokePath.lineTo(x, y)
                    }
                }
                val firstAlt = sorted.first().altitudeDeg.coerceIn(0.0, 90.0)
                val endY = (1.0 - firstAlt / 90.0).toFloat() * h
                fillPath.lineTo(w, endY)
                fillPath.lineTo(w, h)
                fillPath.close()
                strokePath.lineTo(w, endY)

                drawPath(fillPath, color = Color(0xFF1B3454).copy(alpha = 0.72f))
                drawPath(
                    strokePath,
                    color = if (editable) Color(0xFF9DF0FF) else Color(0xFF67D2FF),
                    style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            if (anchorAzimuthDeg != null) {
                val ax = (((anchorAzimuthDeg % 360.0) + 360.0) % 360.0 / 360.0).toFloat() * w
                drawLine(
                    color = Color(0xFFFFC857),
                    start = Offset(ax, 0f),
                    end = Offset(ax, h),
                    strokeWidth = 2.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E1B30))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("N 0°", "E 90°", "S 180°", "W 270°", "N 360°").forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9FB8D8)
                )
            }
        }
    }
}

internal fun applyPanoramaEditSegment(
    current: List<HorizonPoint>,
    azStart: Double,
    altStart: Double,
    azEnd: Double,
    altEnd: Double
): List<HorizonPoint> {
    if (current.isEmpty()) return current
    return HorizonDomainBridge.applyEditSegment(
        points = current,
        azStartDeg = azStart,
        altStartDeg = altStart,
        azEndDeg = azEnd,
        altEndDeg = altEnd
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()
