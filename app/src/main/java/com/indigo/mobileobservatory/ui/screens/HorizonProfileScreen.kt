package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.Color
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
import com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard
import com.indigo.mobileobservatory.ui.components.ObservatoryTopAppBar
import com.indigo.mobileobservatory.ui.components.SettingsExitConfirmation
import com.indigo.mobileobservatory.ui.components.rememberSettingsExitState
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
    var initialPoints by remember { mutableStateOf<List<HorizonPoint>>(emptyList()) }
    val exit = rememberSettingsExitState()
    var creating by remember { mutableStateOf(false) }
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
        displayPoints = emptyList()
        if (current != null && current.points.isNotEmpty()) {
            val sampled = withContext(Dispatchers.Default) {
                runCatching { HorizonDomainBridge.sampleUniform(current.points, 2.0) }
                    .getOrDefault(current.points)
            }
            displayPoints = sampled
        }
    }

    val summaryPoints = if (editingActiveRidge) editPoints else activeProfile?.points.orEmpty()
    LaunchedEffect(summaryPoints) {
        activeSummary = if (summaryPoints.isEmpty()) null else withContext(Dispatchers.Default) {
            runCatching { HorizonDomainBridge.summarizeProfile(summaryPoints) }.getOrNull()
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

    fun saveRidge() {
        val current = activeProfile ?: return
        if (exit.saving || !editingActiveRidge) return
        val points = editPoints
        exit.saving = true
        exit.saveError = null
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    checkNotNull(repo.updatePoints(current.id, points))
                }
                editingActiveRidge = false
                exit.dirty = false
                onActiveProfileChanged(updated)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                val error = context.getString(R.string.wf_edit_failed)
                exit.saveError = error
                scope.launch { snackbarHostState.showSnackbar(error) }
            } finally {
                exit.saving = false
            }
        }
    }

    RegisterSettingsExitGuard(exit)
    SideEffect {
        exit.dirty = editingActiveRidge && editPoints != initialPoints
        exit.canSave = editingActiveRidge && activeProfile != null && editPoints.isNotEmpty()
        exit.save = ::saveRidge
        exit.clearDraft = { editingActiveRidge = false }
        exit.register("end-ridge-edit") { editingActiveRidge = false }
        exit.register("close-horizon", onBack)
    }
    val back = { exit.request(if (editingActiveRidge) "end-ridge-edit" else "close-horizon") }
    BackHandler(enabled = rememberPageForeground(), onBack = back)
    SettingsExitConfirmation(exit)
    val canSwitchProfile = !editingActiveRidge && !exit.saving && !creating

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
            ObservatoryTopAppBar(
                title = stringResource(R.string.horizon_profiles_title),
                onBack = back,
                actions = {
                    IconButton(
                        enabled = canSwitchProfile,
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
                    enabled = canSwitchProfile,
                    onClick = ::launchScanner,
                    modifier = Modifier.testTag("horizon-scan-button"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.horizon_scan_action))
                }
                OutlinedButton(
                    enabled = canSwitchProfile,
                    onClick = { importLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                    modifier = Modifier.testTag("horizon-import-button"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_import_hrz))
                }
                OutlinedButton(
                    enabled = canSwitchProfile,
                    modifier = Modifier.testTag("horizon-create-manual"),
                    onClick = {
                        creating = true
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
                            creating = false
                            val created = saved.getOrElse {
                                editSession.cancelPendingManualCreation()
                                snackbarHostState.showSnackbar(context.getString(R.string.horizon_create_failed))
                                return@launch
                            }
                            if (repo.activeProfile.value?.id == created.id) {
                                initialPoints = flat
                                editPoints = flat
                                editingActiveRidge = true
                                onActiveProfileChanged(created)
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.small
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
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        contentColor = if (current.northCalibrated) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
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
                            editable = editingActiveRidge && !exit.saving,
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
                                    enabled = !exit.saving,
                                    onClick = ::saveRidge,
                                    modifier = Modifier.weight(1f),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_save_edits))
                                }
                                OutlinedButton(
                                    enabled = !exit.saving,
                                    onClick = back,
                                    modifier = Modifier.weight(1f),
                                    shape = MaterialTheme.shapes.small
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
                                    enabled = displayPoints.isNotEmpty() && canSwitchProfile,
                                    onClick = {
                                        initialPoints = displayPoints
                                        editPoints = displayPoints
                                        editingActiveRidge = true
                                    },
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_edit_ridge))
                                }
                                FilledTonalButton(onClick = { showCalibrateDialog = true }, shape = MaterialTheme.shapes.small) {
                                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.horizon_calibrate_north))
                                }
                                OutlinedButton(onClick = { startExport(current) }, shape = MaterialTheme.shapes.small) {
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
                                    .clickable(enabled = canSwitchProfile) {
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
                                    enabled = canSwitchProfile,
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
                                IconButton(enabled = canSwitchProfile, onClick = { deletingProfile = profile }) {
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
                    label = { Text(stringResource(R.string.horizon_north_mode_compass)) },
                    shape = MaterialTheme.shapes.small
                )
            }
            FilterChip(
                selected = mode == HorizonNorthMode.CELESTIAL,
                onClick = { mode = HorizonNorthMode.CELESTIAL },
                label = { Text(stringResource(R.string.horizon_north_mode_celestial)) },
                shape = MaterialTheme.shapes.small
            )
            FilterChip(
                selected = mode == HorizonNorthMode.BEARING,
                onClick = { mode = HorizonNorthMode.BEARING },
                label = { Text(stringResource(R.string.horizon_north_mode_bearing)) },
                shape = MaterialTheme.shapes.small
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
                                },
                                shape = MaterialTheme.shapes.small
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
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small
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
                            label = { Text(label) },
                            shape = MaterialTheme.shapes.small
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
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_north_apply))
                }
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
