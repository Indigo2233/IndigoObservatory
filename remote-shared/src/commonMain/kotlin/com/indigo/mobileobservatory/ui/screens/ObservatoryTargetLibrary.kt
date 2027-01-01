@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import com.indigo.mobileobservatory.ui.components.ObservatoryTopAppBar
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

enum class ObservatoryTargetLibraryFilter {
    ALL,
    SOLAR,
    STAR,
    CLUSTER,
    NEBULA,
    GALAXY
}

data class ObservatoryTargetLibraryEntry(
    val id: String,
    val title: String,
    val type: String,
    val raHours: Double,
    val decDegrees: Double,
    val magnitude: Double? = null,
    val solarSystem: Boolean = false,
    val searchText: String = "",
    val selected: Boolean = false,
    val visibilitySummary: String? = null,
    val isObstructedNow: Boolean = false
)

@Composable
fun ObservatoryTargetLibraryContent(
    entries: List<ObservatoryTargetLibraryEntry>,
    query: String,
    onQueryChange: (String) -> Unit,
    filter: ObservatoryTargetLibraryFilter,
    onFilterChange: (ObservatoryTargetLibraryFilter) -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    showSolarFilter: Boolean = entries.any { it.solarSystem },
    showSequenceActions: Boolean = true,
    onGuideTo: ((ObservatoryTargetLibraryEntry) -> Unit)? = null,
    onSelectTarget: ((ObservatoryTargetLibraryEntry) -> Unit)? = null,
    onAddToSequence: (ObservatoryTargetLibraryEntry) -> Unit = {}
) {
    val libraryFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishSearch() {
        keyboard?.hide()
        // On Android 8 clearing window focus can immediately refocus the
        // editor. Keep focus on the page while the results regain their space.
        libraryFocus.requestFocus()
    }
    val isSolar = filter == ObservatoryTargetLibraryFilter.SOLAR
    val needle = query.filterNot { it.isWhitespace() }.lowercase()
    fun matchesQuery(text: String): Boolean =
        needle.isEmpty() || text.filterNot { it.isWhitespace() }.lowercase().contains(needle)
    val visible = remember(entries, filter, needle, showSolarFilter) {
        entries.filter { entry ->
            val solarMatch = if (filter == ObservatoryTargetLibraryFilter.SOLAR) {
                entry.solarSystem
            } else {
                !showSolarFilter || !entry.solarSystem
            }
            val filterMatch = when (filter) {
                ObservatoryTargetLibraryFilter.ALL,
                ObservatoryTargetLibraryFilter.SOLAR -> true
                ObservatoryTargetLibraryFilter.STAR -> entry.type.contains("star", ignoreCase = true)
                ObservatoryTargetLibraryFilter.CLUSTER ->
                    entry.type.contains("cluster", ignoreCase = true) ||
                        entry.type.contains("association", ignoreCase = true)
                ObservatoryTargetLibraryFilter.NEBULA ->
                    entry.type.contains("nebula", ignoreCase = true) ||
                        entry.type.contains("hii", ignoreCase = true) ||
                        entry.type.contains("remnant", ignoreCase = true)
                ObservatoryTargetLibraryFilter.GALAXY -> entry.type.contains("galaxy", ignoreCase = true)
            }
            val queryMatch = matchesQuery(entry.title) ||
                matchesQuery(entry.type) ||
                matchesQuery(entry.searchText)
            solarMatch && filterMatch && queryMatch
        }
    }
    val filterScroll = rememberScrollState()
    val listState = key(query, filter) { rememberLazyListState() }

    val filters: @Composable (Modifier, Boolean) -> Unit = { space, compact ->
        Column(space, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val search = stringResource(Res.string.target_library_search)
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().testTag("target-picker-search")
                    .then(if (compact) Modifier.semantics { contentDescription = search } else Modifier),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { finishSearch() }),
                label = if (compact) null else ({ Text(search) }),
                placeholder = {
                    Text(
                        if (compact) search else stringResource(Res.string.star_map_search_hint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
            Row(
                Modifier.horizontalScroll(filterScroll),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showSolarFilter) {
                    FilterChip(
                        selected = isSolar,
                        onClick = { onFilterChange(ObservatoryTargetLibraryFilter.SOLAR) },
                        label = { Text(stringResource(Res.string.target_library_solar_system)) },
                        shape = MaterialTheme.shapes.small
                    )
                }
                ObservatoryTargetLibraryFilter.entries.forEach { option ->
                    if (option == ObservatoryTargetLibraryFilter.SOLAR) return@forEach
                    FilterChip(
                        selected = filter == option,
                        onClick = { onFilterChange(option) },
                        label = {
                            Text(
                                stringResource(
                                    when (option) {
                                        ObservatoryTargetLibraryFilter.ALL ->
                                            if (showSolarFilter) Res.string.target_library_all_deep_sky
                                            else Res.string.target_library_filter_all
                                        ObservatoryTargetLibraryFilter.STAR ->
                                            Res.string.target_library_filter_star
                                        ObservatoryTargetLibraryFilter.CLUSTER ->
                                            Res.string.target_library_filter_cluster
                                        ObservatoryTargetLibraryFilter.NEBULA ->
                                            Res.string.target_library_filter_nebula
                                        ObservatoryTargetLibraryFilter.GALAXY ->
                                            Res.string.target_library_filter_galaxy
                                        ObservatoryTargetLibraryFilter.SOLAR ->
                                            Res.string.target_library_solar_system
                                    }
                                )
                            )
                        },
                        shape = MaterialTheme.shapes.small
                    )
                }
            }
        }
    }
    BoxWithConstraints(modifier.focusRequester(libraryFocus).focusTarget()) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val sideBySide = maxWidth >= 400.dp && maxWidth > maxHeight &&
            maxHeight < 220.dp * fontScale
        val filterWidth = minOf(200.dp, maxWidth * .34f)
        val listWidth = if (sideBySide) maxWidth - filterWidth - 12.dp else maxWidth
        val actionWidth = ((listWidth - 28.dp) * .5f).coerceAtLeast(0.dp)
        val actionsPerLine = if (listWidth < 520.dp * fontScale) 1 else 2
        val noResults = !loading && visible.isEmpty()
        val list: @Composable (Modifier) -> Unit = { listSpace ->
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(
                    if (actionsPerLine == 1 && showSequenceActions && !isSolar) 4.dp else 8.dp
                ),
                modifier = listSpace.testTag("target-results")
            ) {
                if (noResults) item {
                    Text(stringResource(Res.string.target_library_no_results))
                }
                if (loading) item(key = "loading") {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    items(visible, key = { it.id }) { entry ->
                        TargetResultCard(
                            title = entry.title,
                            type = entryTypeLabel(entry),
                            details = if (entry.solarSystem) null else stringResource(
                                Res.string.target_library_meta,
                                entry.magnitude?.let { formatDecimal(it, 1) } ?: "—",
                                formatDecimal(entry.raHours, 2),
                                formatDecimal(entry.decDegrees, 1)
                            ),
                            selected = entry.selected,
                            visibilitySummary = entry.visibilitySummary,
                            isObstructedNow = entry.isObstructedNow,
                            onClick = {
                                finishSearch()
                                if (onSelectTarget != null) onSelectTarget(entry)
                                else onGuideTo?.invoke(entry)
                            },
                            modifier = Modifier.testTag("target-option-${entry.id}")
                        ) {
                            if (!isSolar && (onGuideTo != null || showSequenceActions)) {
                                FlowRow(
                                    Modifier.widthIn(max = actionWidth).testTag("target-result-actions"),
                                    maxItemsInEachRow = actionsPerLine,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)
                                ) {
                                    if (onGuideTo != null) {
                                        TextButton(
                                            onClick = {
                                                finishSearch()
                                                onGuideTo(entry)
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                            contentPadding = PaddingValues(horizontal = 6.dp)
                                        ) {
                                            Text(stringResource(Res.string.target_library_guide))
                                        }
                                    }
                                    if (showSequenceActions) {
                                        TextButton(
                                            onClick = {
                                                finishSearch()
                                                onAddToSequence(entry)
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                            contentPadding = PaddingValues(horizontal = 6.dp)
                                        ) {
                                            Text(stringResource(Res.string.sequence_add_from_star_map))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (sideBySide) {
            val compact = maxHeight < 72.dp * fontScale
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                filters(Modifier.width(filterWidth).verticalScroll(rememberScrollState()), compact)
                list(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                filters(Modifier.fillMaxWidth(), false)
                list(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/**
 * Page state shared by every target library page: independent deep-sky and
 * solar-system search texts plus the active catalog filter.
 */
@Stable
class ObservatoryTargetLibraryState internal constructor(
    filter: ObservatoryTargetLibraryFilter,
    catalogQuery: String,
    solarQuery: String
) {
    var filter by mutableStateOf(filter)
        private set
    var catalogQuery by mutableStateOf(catalogQuery)
        private set
    var solarQuery by mutableStateOf(solarQuery)
        private set

    val isSolar: Boolean
        get() = filter == ObservatoryTargetLibraryFilter.SOLAR
    val query: String
        get() = if (isSolar) solarQuery else catalogQuery

    fun selectFilter(value: ObservatoryTargetLibraryFilter) {
        filter = value
    }

    fun updateQuery(value: String) {
        if (isSolar) solarQuery = value else catalogQuery = value
    }
}

private val TargetLibraryStateSaver = listSaver<ObservatoryTargetLibraryState, String>(
    save = { listOf(it.filter.name, it.catalogQuery, it.solarQuery) },
    restore = { saved ->
        ObservatoryTargetLibraryState(
            filter = ObservatoryTargetLibraryFilter.entries.firstOrNull { option ->
                option.name == saved.getOrNull(0)
            } ?: ObservatoryTargetLibraryFilter.ALL,
            catalogQuery = saved.getOrNull(1).orEmpty(),
            solarQuery = saved.getOrNull(2).orEmpty()
        )
    }
)

@Composable
fun rememberObservatoryTargetLibraryState(
    initialFilter: ObservatoryTargetLibraryFilter = ObservatoryTargetLibraryFilter.ALL
): ObservatoryTargetLibraryState =
    rememberSaveable(saver = TargetLibraryStateSaver) {
        ObservatoryTargetLibraryState(initialFilter, "", "")
    }

/** Keeps touches inside a full-screen page from reaching content behind it. */
private fun Modifier.consumePagePointerInput(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
}

/**
 * Full-screen target library page shared by the Android host route, the remote
 * workspace route and the star-map picker overlay. Title, back action, search,
 * filters and result cards live here; callers supply entries and actions.
 */
@Composable
fun ObservatoryTargetLibraryPage(
    entries: List<ObservatoryTargetLibraryEntry>,
    state: ObservatoryTargetLibraryState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    loading: Boolean = false,
    showSolarFilter: Boolean = entries.any { it.solarSystem },
    showSequenceActions: Boolean = true,
    backEnabled: Boolean = true,
    onGuideTo: ((ObservatoryTargetLibraryEntry) -> Unit)? = null,
    onSelectTarget: ((ObservatoryTargetLibraryEntry) -> Unit)? = null,
    onAddToSequence: (ObservatoryTargetLibraryEntry) -> Unit = {}
) {
    LaunchedEffect(showSolarFilter) {
        if (!showSolarFilter && state.filter == ObservatoryTargetLibraryFilter.SOLAR) {
            state.selectFilter(ObservatoryTargetLibraryFilter.ALL)
        }
    }
    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("target-library-page")
            .consumePagePointerInput(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        ObservatoryPopupBackHandler(enabled = backEnabled, onBack = onDismiss)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // In landscape an IME can leave less height than the app bar.
            // Keep the search field mounted and the back action reachable.
            val inlineBack = maxWidth >= 400.dp && maxHeight < 144.dp
            val back = Modifier.testTag("target-library-back")
            if (inlineBack) ObservatoryBackButton(onDismiss, back)
            Scaffold(
                modifier = Modifier.fillMaxSize().padding(start = if (inlineBack) 48.dp else 0.dp),
                topBar = {
                    if (!inlineBack) ObservatoryTopAppBar(
                        title = title ?: stringResource(Res.string.target_library_title),
                        onBack = onDismiss,
                        backModifier = back
                    )
                }
            ) { padding ->
                ObservatoryTargetLibraryContent(
                    entries = entries,
                    query = state.query,
                    onQueryChange = state::updateQuery,
                    filter = state.filter,
                    onFilterChange = state::selectFilter,
                    loading = loading,
                    showSolarFilter = showSolarFilter,
                    showSequenceActions = showSequenceActions,
                    onGuideTo = onGuideTo,
                    onSelectTarget = onSelectTarget,
                    onAddToSequence = onAddToSequence,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(horizontal = 16.dp, vertical = if (inlineBack) 0.dp else 8.dp)
                )
            }
        }
    }
}

/**
 * Catalog-backed target library page for the remote workspace and star-map
 * picker. Both routes share the same page host and entry mapping.
 */
@Composable
fun ObservatoryTargetLibraryPage(
    targets: List<ObservatoryTargetUi>,
    selectedId: String?,
    showSequenceActions: Boolean,
    onSelect: (ObservatoryTargetUi) -> Unit,
    onAddToSequence: (ObservatoryTargetUi) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    onGuideTo: ((ObservatoryTargetUi) -> Unit)? = null
) {
    val entries = remember(targets, selectedId) {
        targets.map { target ->
            val solar = target.type.equals("Solar system", ignoreCase = true)
            ObservatoryTargetLibraryEntry(
                id = target.id,
                title = if (solar) target.name else "${target.id} · ${target.name}",
                type = if (solar) solarTypeCode(target.id) else target.type,
                raHours = target.raHours,
                decDegrees = target.decDegrees,
                magnitude = target.magnitude,
                solarSystem = solar,
                selected = selectedId == target.id,
                searchText = buildString {
                    append(target.id)
                    append(' ')
                    append(target.name)
                    append(' ')
                    append(target.type)
                    target.aliases.forEach { append(' '); append(it) }
                }
            )
        }
    }
    val byId = remember(targets) { targets.associateBy { it.id } }
    val selectedIsSolar = selectedId != null &&
        byId[selectedId]?.type?.equals("Solar system", ignoreCase = true) == true
    val state = rememberObservatoryTargetLibraryState(
        initialFilter = if (selectedIsSolar) {
            ObservatoryTargetLibraryFilter.SOLAR
        } else {
            ObservatoryTargetLibraryFilter.ALL
        }
    )
    ObservatoryTargetLibraryPage(
        entries = entries,
        state = state,
        onDismiss = onDismiss,
        modifier = modifier,
        showSequenceActions = showSequenceActions,
        backEnabled = backEnabled,
        onGuideTo = onGuideTo?.let { callback ->
            { entry -> byId[entry.id]?.let(callback) }
        },
        onSelectTarget = { entry -> byId[entry.id]?.let(onSelect) },
        onAddToSequence = { entry -> byId[entry.id]?.let(onAddToSequence) }
    )
}

@Composable
private fun TargetResultCard(
    title: String,
    type: String,
    details: String? = null,
    selected: Boolean,
    visibilitySummary: String? = null,
    isObstructedNow: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {}
) {
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(
                Modifier.weight(1f).padding(vertical = 8.dp).testTag("target-result-details")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FlowRow(
                        Modifier.weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(title, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleSmall)
                        Text(
                            type,
                            Modifier.alignByBaseline(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (selected) {
                        Icon(
                            Icons.Default.Check,
                            stringResource(Res.string.selected_target),
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (details != null) {
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!visibilitySummary.isNullOrBlank()) {
                    val pillBg = if (isObstructedNow) {
                        ObservatoryTheme.colors.status.active.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    }
                    val pillInk = if (isObstructedNow) {
                        ObservatoryTheme.colors.status.active
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        color = pillBg,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.padding(top = 4.dp).testTag("target-visibility-pill")
                    ) {
                        Text(
                            text = visibilitySummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = pillInk,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            actions()
        }
    }
}

@Composable
private fun entryTypeLabel(entry: ObservatoryTargetLibraryEntry): String {
    if (entry.solarSystem) {
        return stringResource(
            when (entry.type.uppercase()) {
                "MOON" -> Res.string.target_library_satellite
                "SUN" -> Res.string.target_library_star
                "PLUTO" -> Res.string.target_library_dwarf_planet
                else -> Res.string.target_library_planet
            }
        )
    }
    return catalogTypeLabel(entry.type)
}

@Composable
private fun catalogTypeLabel(type: String): String {
    val res = when (type) {
        "Star" -> Res.string.target_library_star
        "Double Star" -> Res.string.catalog_type_double_star
        "Open Cluster" -> Res.string.catalog_type_open_cluster
        "Globular Cluster" -> Res.string.catalog_type_globular_cluster
        "Cluster" -> Res.string.catalog_type_cluster
        "Star Association" -> Res.string.catalog_type_association
        "Nebula" -> Res.string.catalog_type_nebula
        "Planetary Nebula" -> Res.string.catalog_type_planetary_nebula
        "Emission Nebula" -> Res.string.catalog_type_emission_nebula
        "Reflection Nebula" -> Res.string.catalog_type_reflection_nebula
        "Dark Nebula" -> Res.string.catalog_type_dark_nebula
        "Cluster + Nebula" -> Res.string.catalog_type_cluster_nebula
        "HII Region" -> Res.string.catalog_type_hii_region
        "Supernova Remnant" -> Res.string.catalog_type_supernova_remnant
        "Nova" -> Res.string.catalog_type_nova
        "Galaxy" -> Res.string.catalog_type_galaxy
        "Galaxy Pair" -> Res.string.catalog_type_galaxy_pair
        "Galaxy Triplet" -> Res.string.catalog_type_galaxy_triplet
        "Galaxy Group" -> Res.string.catalog_type_galaxy_group
        "Other" -> Res.string.catalog_type_other
        else -> return type
    }
    return stringResource(res)
}

private fun solarTypeCode(id: String): String = when (id.trim().uppercase()) {
    "MOON" -> "MOON"
    "SUN" -> "SUN"
    "PLUTO" -> "PLUTO"
    else -> "PLANET"
}
