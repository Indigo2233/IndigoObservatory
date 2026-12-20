package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.camera.CaptureTargetNames
import com.indigo.mobileobservatory.catalog.AssetDeepSkyCatalog
import com.indigo.mobileobservatory.catalog.CatalogBrowseFilter
import com.indigo.mobileobservatory.catalog.CatalogObject
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import com.indigo.mobileobservatory.ui.components.captureTargetDisplayName
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Target library. The visual list, filters and cards are shared with the Web
 * remote client; Android supplies the catalog loader and site ranking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TargetLibraryScreen(
    onBack: () -> Unit,
    onGuideTo: (CatalogObject) -> Unit = {},
    onSelectTarget: ((CatalogObject) -> Unit)? = null,
    onAddToSequence: (CatalogObject) -> Unit = {},
    showSequenceActions: Boolean = true,
    onSelectSolarSystemTarget: ((String) -> Unit)? = null,
    captureTargetName: String? = null,
    onGuideSolarSystemTarget: ((String, String) -> Unit)? = null
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (onSelectSolarSystemTarget != null || onGuideSolarSystemTarget != null) {
                                R.string.wf_choose_target
                            } else {
                                R.string.target_library_title
                            }
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Default.ArrowBack,
                            stringResource(R.string.back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        TargetLibraryContent(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            onGuideTo = onGuideTo,
            onSelectTarget = onSelectTarget,
            onAddToSequence = onAddToSequence,
            showSequenceActions = showSequenceActions,
            onSelectSolarSystemTarget = onSelectSolarSystemTarget,
            captureTargetName = captureTargetName,
            onGuideSolarSystemTarget = onGuideSolarSystemTarget
        )
    }
}

@Composable
fun TargetLibraryContent(
    onGuideTo: (CatalogObject) -> Unit,
    onSelectTarget: ((CatalogObject) -> Unit)? = null,
    onAddToSequence: (CatalogObject) -> Unit = {},
    showSequenceActions: Boolean = true,
    modifier: Modifier = Modifier,
    onSelectSolarSystemTarget: ((String) -> Unit)? = null,
    captureTargetName: String? = null,
    onGuideSolarSystemTarget: ((String, String) -> Unit)? = null
) {
    val context = LocalContext.current
    val catalog = remember { AssetDeepSkyCatalog(context.applicationContext) }
    val hasSolarTab = onSelectSolarSystemTarget != null || onGuideSolarSystemTarget != null
    var catalogQuery by rememberSaveable { mutableStateOf("") }
    var solarQuery by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(hasSolarTab) {
        mutableStateOf(ObservatoryTargetLibraryFilter.ALL)
    }
    var site by remember { mutableStateOf<ObserverSite?>(null) }
    val activeHorizon by remember {
        com.indigo.mobileobservatory.horizon.HorizonProfileRepository.shared(context)
    }.activeProfile.collectAsState()
    var results by remember { mutableStateOf<List<CatalogObject>?>(null) }
    var horizonById by remember {
        mutableStateOf<Map<String, com.indigo.mobileobservatory.horizon.HorizonRankedTarget>>(emptyMap())
    }
    val isSolar = filter == ObservatoryTargetLibraryFilter.SOLAR
    val query = if (isSolar) solarQuery else catalogQuery
    val solarNames = remember(hasSolarTab, onGuideSolarSystemTarget) {
        if (!hasSolarTab) {
            emptyList()
        } else if (onGuideSolarSystemTarget != null) {
            PushSolarBody.entries.map { it.name }
        } else {
            CaptureTargetNames.solarSystemTargets
        }
    }
    val solarEntries = solarNames.map { name ->
        val label = captureTargetDisplayName(name)
        ObservatoryTargetLibraryEntry(
            id = name,
            title = label,
            type = solarTypeCode(name),
            raHours = 0.0,
            decDegrees = 0.0,
            solarSystem = true,
            searchText = "$name $label",
            selected = captureTargetName == name
        )
    }

    LaunchedEffect(hasSolarTab) {
        if (!hasSolarTab && filter == ObservatoryTargetLibraryFilter.SOLAR) {
            filter = ObservatoryTargetLibraryFilter.ALL
        }
    }
    LaunchedEffect(Unit) {
        if (!PhoneSiteProvider.canResolveSite(context)) return@LaunchedEffect
        site = runCatching {
            withContext(Dispatchers.Default) { PhoneSiteProvider.currentSite(context) }
        }.getOrNull()
    }
    LaunchedEffect(catalogQuery, filter, site, activeHorizon) {
        val category = filter.toCatalogBrowseFilter() ?: return@LaunchedEffect
        val resolvedSite = site
        val profile = activeHorizon?.takeIf { it.points.isNotEmpty() }
        val computed = withContext(Dispatchers.Default) {
            if (query.isBlank()) {
                if (resolvedSite != null && profile != null) {
                    val ranked = com.indigo.mobileobservatory.catalog.VisibilityRanker.suggestWithHorizon(
                        objects = catalog.all(),
                        site = resolvedSite,
                        horizonProfile = profile,
                        instant = Instant.now(),
                        filter = category
                    )
                    ranked.map { it.catalogObject } to ranked.associate { it.catalogObject.id to it.visibility }
                } else {
                    catalog.suggest(resolvedSite, Instant.now(), filter = category, horizonProfile = profile) to emptyMap()
                }
            } else {
                val matched = catalog.search(query, category)
                val map = if (resolvedSite != null && profile != null && matched.isNotEmpty()) {
                    runCatching {
                        com.indigo.mobileobservatory.catalog.VisibilityRanker.suggestWithHorizon(
                            objects = matched,
                            site = resolvedSite,
                            horizonProfile = profile,
                            instant = Instant.now(),
                            limit = matched.size,
                            includeAll = true
                        ).associate { it.catalogObject.id to it.visibility }
                    }.getOrDefault(emptyMap())
                } else emptyMap()
                matched to map
            }
        }
        results = computed.first
        horizonById = computed.second
    }
    val objectsById = remember(results) { results.orEmpty().associateBy { it.id } }
    val deepEntries = remember(results, horizonById, captureTargetName) {
        val zone = java.time.ZoneId.systemDefault()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        fun fmtEpoch(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(fmt)
        results.orEmpty().map { obj ->
            val title = "${obj.id} · ${obj.name}"
            val rank = horizonById[obj.id]
            val summary = rank?.let { r ->
                val clearance = kotlin.math.round(r.clearanceDeg).toInt()
                val horizonDeg = kotlin.math.round(r.horizonAltitudeDeg).toInt()
                val startMs = r.nextWindowStartMillis
                val endMs = r.nextWindowEndMillis
                when {
                    r.isVisibleNow && startMs != null && endMs != null ->
                        context.getString(R.string.horizon_target_clear_window, fmtEpoch(startMs), fmtEpoch(endMs), clearance)
                    r.isVisibleNow ->
                        context.getString(R.string.horizon_target_clear_now, clearance)
                    startMs != null ->
                        context.getString(R.string.horizon_target_blocked_until, horizonDeg, fmtEpoch(startMs))
                    r.isObstructedNow ->
                        context.getString(R.string.horizon_target_blocked_tonight, horizonDeg)
                    else -> null
                }
            }
            ObservatoryTargetLibraryEntry(
                id = obj.id,
                title = title,
                type = obj.type,
                raHours = obj.raHours,
                decDegrees = obj.decDeg,
                magnitude = obj.magnitude,
                solarSystem = false,
                searchText = (listOf(obj.id, obj.name, obj.type) + obj.aliases).joinToString(" "),
                selected = captureTargetName == title,
                visibilitySummary = summary,
                isObstructedNow = rank?.isObstructedNow == true
            )
        }
    }
    ObservatoryTargetLibraryContent(
        entries = if (isSolar) solarEntries else deepEntries,
        query = query,
        onQueryChange = {
            if (isSolar) solarQuery = it else catalogQuery = it
        },
        filter = filter,
        onFilterChange = { filter = it },
        modifier = modifier,
        loading = !isSolar && results == null,
        showSolarFilter = hasSolarTab,
        showSequenceActions = showSequenceActions,
        onGuideTo = { entry ->
            if (entry.solarSystem) {
                onGuideSolarSystemTarget?.invoke(entry.id, entry.title)
            } else {
                objectsById[entry.id]?.let(onGuideTo)
            }
        },
        onSelectTarget = if (onSelectSolarSystemTarget != null || onSelectTarget != null) {
            { entry ->
                if (entry.solarSystem) {
                    onSelectSolarSystemTarget?.invoke(entry.id)
                } else {
                    objectsById[entry.id]?.let { (onSelectTarget ?: onGuideTo)(it) }
                }
            }
        } else {
            null
        },
        onAddToSequence = { entry ->
            if (!entry.solarSystem) objectsById[entry.id]?.let(onAddToSequence)
        }
    )
}

private fun ObservatoryTargetLibraryFilter.toCatalogBrowseFilter(): CatalogBrowseFilter? = when (this) {
    ObservatoryTargetLibraryFilter.ALL -> CatalogBrowseFilter.ALL
    ObservatoryTargetLibraryFilter.SOLAR -> null
    ObservatoryTargetLibraryFilter.STAR -> CatalogBrowseFilter.STAR
    ObservatoryTargetLibraryFilter.CLUSTER -> CatalogBrowseFilter.CLUSTER
    ObservatoryTargetLibraryFilter.NEBULA -> CatalogBrowseFilter.NEBULA
    ObservatoryTargetLibraryFilter.GALAXY -> CatalogBrowseFilter.GALAXY
}

private fun solarTypeCode(name: String): String = when (name.trim().uppercase()) {
    "MOON" -> "MOON"
    "SUN" -> "SUN"
    "PLUTO" -> "PLUTO"
    else -> "PLANET"
}
