@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens.sequence

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.SequenceCatalogEntry
import com.indigo.mobileobservatory.sequence.SequenceInstructionCategory
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SequenceSlot
import com.indigo.mobileobservatory.sequence.catalog.SupportLevel
import com.indigo.mobileobservatory.sequence.sequenceCatalog
import com.indigo.mobileobservatory.sequence.sequenceInstructionCategory
import com.indigo.mobileobservatory.sequence.sequenceSlotField
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.SequenceInputField
import com.indigo.mobileobservatory.ui.components.SequenceInlineNotice
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

internal enum class SequenceAddTab { Instructions, Templates, Targets }

private val categoryOrder = listOf(
    SequenceInstructionCategory.Camera,
    SequenceInstructionCategory.Mount,
    SequenceInstructionCategory.FilterWheel,
    SequenceInstructionCategory.Focuser,
    SequenceInstructionCategory.Guider,
    SequenceInstructionCategory.Rotator,
    SequenceInstructionCategory.Workflow,
    SequenceInstructionCategory.Other
)

@Composable
private fun categoryTitle(category: SequenceInstructionCategory): String = stringResource(
    when (category) {
        SequenceInstructionCategory.Camera -> Res.string.sequence_category_camera
        SequenceInstructionCategory.Mount -> Res.string.sequence_category_mount
        SequenceInstructionCategory.FilterWheel -> Res.string.sequence_category_filter_wheel
        SequenceInstructionCategory.Focuser -> Res.string.sequence_category_focuser
        SequenceInstructionCategory.Guider -> Res.string.sequence_category_guider
        SequenceInstructionCategory.Rotator -> Res.string.sequence_category_rotator
        SequenceInstructionCategory.Workflow -> Res.string.sequence_category_workflow
        SequenceInstructionCategory.Other -> Res.string.sequence_category_other
    }
)

@Composable
internal fun SequenceAddPanel(
    slot: SequenceSlot,
    chinese: Boolean,
    templates: List<String>,
    onPickInstruction: (SequenceCatalogEntry) -> Unit,
    onPickTemplate: (String) -> Unit,
    skyTarget: SequenceSkyTarget? = null,
    onAddSkyTarget: () -> Unit = {},
    setTemplates: List<String> = emptyList(),
    savedTargets: List<String> = emptyList(),
    onInsertTemplate: (String) -> Unit = {},
    onInsertTarget: (String) -> Unit = {},
    onRenameSnippet: ((kind: String, oldName: String, newName: String) -> Unit)? = null,
    onDeleteSnippet: ((kind: String, name: String) -> Unit)? = null,
    dragEnabled: Boolean = false,
    onDropCatalog: (String, String, String, Int) -> Unit = { _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableStateOf(SequenceAddTab.Instructions) }
    var showAll by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var categoryQuery by remember { mutableStateOf("") }
    var selectedCategoryKey by rememberSaveable(slot) { mutableStateOf<String?>(null) }
    val selectedCategory = selectedCategoryKey?.let { key ->
        SequenceInstructionCategory.entries.firstOrNull { it.name == key }
    }
    val rootScroll = rememberScrollState()
    val categoryScroll = rememberScrollState()
    val categoryScrollOffsets = remember { mutableMapOf<String, Int>() }

    LaunchedEffect(slot) {
        selectedCategoryKey = null
        query = ""
        categoryQuery = ""
        showAll = false
        rootScroll.scrollTo(0)
        categoryScroll.scrollTo(0)
    }
    LaunchedEffect(selectedCategoryKey) {
        categoryScroll.scrollTo(selectedCategoryKey?.let { categoryScrollOffsets[it] } ?: 0)
    }

    val catalogEntries = sequenceCatalog(includeHidden = showAll).filter { it.slot == slot }
    val grouped = catalogEntries.groupBy(::sequenceInstructionCategory)
    fun openCategory(category: SequenceInstructionCategory) {
        selectedCategoryKey = category.name
        categoryQuery = ""
        showAll = false
    }
    fun backToCategories() {
        selectedCategoryKey?.let { key -> categoryScrollOffsets[key] = categoryScroll.value }
        selectedCategoryKey = null
        categoryQuery = ""
    }

    val canNavigateBack = tab == SequenceAddTab.Instructions && (
        selectedCategory != null || categoryQuery.isNotBlank() || query.isNotBlank()
    )
    ObservatoryPopupBackHandler(enabled = canNavigateBack) {
        when {
            categoryQuery.isNotBlank() -> categoryQuery = ""
            selectedCategory != null -> backToCategories()
            else -> query = ""
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = tab == SequenceAddTab.Instructions,
                onClick = { tab = SequenceAddTab.Instructions },
                label = { Text(stringResource(Res.string.sequence_tab_instructions)) },
                shape = MaterialTheme.shapes.small
            )
            FilterChip(
                selected = tab == SequenceAddTab.Templates,
                onClick = { tab = SequenceAddTab.Templates },
                label = { Text(stringResource(Res.string.sequence_templates)) },
                shape = MaterialTheme.shapes.small
            )
            FilterChip(
                selected = tab == SequenceAddTab.Targets,
                onClick = { tab = SequenceAddTab.Targets },
                label = { Text(stringResource(Res.string.sequence_tab_targets)) },
                shape = MaterialTheme.shapes.small
            )
        }
        when (tab) {
            SequenceAddTab.Instructions -> {
                val visibleCategories = categoryOrder.filter { !grouped[it].isNullOrEmpty() }
                val activeCategory = selectedCategory ?: if (query.isBlank() && visibleCategories.size == 1) {
                    visibleCategories.single()
                } else null
                if (activeCategory == null) {
                    SequenceInputField(
                        value = query,
                        onValueChange = { query = it },
                        label = stringResource(Res.string.sequence_search_all_instructions),
                        modifier = Modifier.fillMaxWidth()
                    )
                    ShowHiddenToggle(showAll, { showAll = it })
                    if (query.isBlank()) {
                        CategoryIndex(
                            grouped = grouped,
                            scrollState = rootScroll,
                            onOpen = ::openCategory
                        )
                    } else {
                        GlobalSearchResults(
                            query = query,
                            entries = catalogEntries,
                            chinese = chinese,
                            dragEnabled = dragEnabled,
                            slot = slot,
                            onPick = onPickInstruction,
                            onDrop = onDropCatalog,
                            onClear = { query = "" }
                        )
                    }
                } else {
                    CategoryHeader(
                        category = activeCategory,
                        count = grouped[activeCategory].orEmpty().size,
                        showBack = selectedCategory != null,
                        onBack = ::backToCategories
                    )
                    val categoryName = categoryTitle(activeCategory)
                    SequenceInputField(
                        value = categoryQuery,
                        onValueChange = { categoryQuery = it },
                        label = stringResource(Res.string.sequence_search_category, categoryName),
                        modifier = Modifier.fillMaxWidth()
                    )
                    ShowHiddenToggle(showAll, { showAll = it })
                    val needle = categoryQuery.trim()
                    val categoryEntries = grouped[activeCategory].orEmpty().filter { entry ->
                        needle.isEmpty() ||
                            entry.titleZh.contains(needle, ignoreCase = true) ||
                            entry.titleEn.contains(needle, ignoreCase = true) ||
                            entry.groupZh.contains(needle, ignoreCase = true) ||
                            entry.groupEn.contains(needle, ignoreCase = true)
                    }
                    if (categoryEntries.isEmpty()) {
                        EmptySearchResult(
                            onClear = { categoryQuery = "" },
                            onBack = ::backToCategories,
                            showBack = selectedCategory != null && categoryQuery.isNotBlank()
                        )
                    } else {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 480.dp)
                                .verticalScroll(categoryScroll),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            categoryEntries.forEach { entry ->
                                CatalogEntryRow(
                                    entry = entry,
                                    chinese = chinese,
                                    dragEnabled = dragEnabled,
                                    field = sequenceSlotField(entry.slot),
                                    onPick = { onPickInstruction(entry) },
                                    onDrop = onDropCatalog
                                )
                            }
                        }
                    }
                }
            }
            SequenceAddTab.Templates -> TemplatesContent(
                templates = templates,
                setTemplates = setTemplates,
                onPickTemplate = onPickTemplate,
                onInsertTemplate = onInsertTemplate,
                onRenameSet = onRenameSnippet?.let { fn -> { old, new -> fn("set", old, new) } },
                onDeleteSet = onDeleteSnippet?.let { fn -> { name -> fn("set", name) } }
            )
            SequenceAddTab.Targets -> TargetsContent(
                skyTarget = skyTarget,
                savedTargets = savedTargets,
                onAddSkyTarget = onAddSkyTarget,
                onInsertTarget = onInsertTarget,
                onRenameTarget = onRenameSnippet?.let { fn -> { old, new -> fn("target", old, new) } },
                onDeleteTarget = onDeleteSnippet?.let { fn -> { name -> fn("target", name) } }
            )
        }
    }
}

@Composable
private fun ShowHiddenToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(
            stringResource(Res.string.sequence_show_all_instructions),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun CategoryIndex(
    grouped: Map<SequenceInstructionCategory, List<SequenceCatalogEntry>>,
    scrollState: androidx.compose.foundation.ScrollState,
    onOpen: (SequenceInstructionCategory) -> Unit
) {
    val visibleCategories = categoryOrder.filter { !grouped[it].isNullOrEmpty() }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(Res.string.sequence_categories),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        visibleCategories.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                row.forEach { category ->
                    CategoryCard(
                        title = categoryTitle(category),
                        count = grouped[category].orEmpty().size,
                        onClick = { onOpen(category) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sequence_add_category_${category.name}")
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CategoryCard(
    title: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        selected = false,
        onClick = onClick,
        modifier = modifier.heightIn(min = 60.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(Res.string.sequence_instruction_count, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun CategoryHeader(
    category: SequenceInstructionCategory,
    count: Int,
    showBack: Boolean,
    onBack: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showBack) {
            TextButton(onClick = onBack, modifier = Modifier.testTag("sequence_categories_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(Res.string.sequence_categories))
            }
        }
        Text(
            categoryTitle(category),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            stringResource(Res.string.sequence_instruction_count, count),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun GlobalSearchResults(
    query: String,
    entries: List<SequenceCatalogEntry>,
    chinese: Boolean,
    dragEnabled: Boolean,
    slot: SequenceSlot,
    onPick: (SequenceCatalogEntry) -> Unit,
    onDrop: (String, String, String, Int) -> Unit,
    onClear: () -> Unit
) {
    val needle = query.trim()
    val categoryTitles = listOf(
        categoryTitle(SequenceInstructionCategory.Camera),
        categoryTitle(SequenceInstructionCategory.Mount),
        categoryTitle(SequenceInstructionCategory.FilterWheel),
        categoryTitle(SequenceInstructionCategory.Focuser),
        categoryTitle(SequenceInstructionCategory.Guider),
        categoryTitle(SequenceInstructionCategory.Rotator),
        categoryTitle(SequenceInstructionCategory.Workflow),
        categoryTitle(SequenceInstructionCategory.Other)
    )
    val matchesByCategory = categoryOrder.mapIndexedNotNull { index, category ->
        val title = categoryTitles[index]
        val matches = entries.filter { entry ->
            sequenceInstructionCategory(entry) == category && (
                entry.titleZh.contains(needle, ignoreCase = true) ||
                    entry.titleEn.contains(needle, ignoreCase = true) ||
                    entry.groupZh.contains(needle, ignoreCase = true) ||
                    entry.groupEn.contains(needle, ignoreCase = true) ||
                    title.contains(needle, ignoreCase = true)
                )
        }
        if (matches.isEmpty()) null else category to matches
    }
    if (matchesByCategory.isEmpty()) {
        EmptySearchResult(onClear = onClear, onBack = {}, showBack = false)
        return
    }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        matchesByCategory.forEach { (category, categoryEntries) ->
            Text(
                categoryTitle(category),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            categoryEntries.forEach { entry ->
                CatalogEntryRow(
                    entry = entry,
                    chinese = chinese,
                    dragEnabled = dragEnabled,
                    field = sequenceSlotField(slot),
                    onPick = { onPick(entry) },
                    onDrop = onDrop
                )
            }
        }
    }
}

@Composable
private fun EmptySearchResult(
    onClear: () -> Unit,
    onBack: () -> Unit,
    showBack: Boolean
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(Res.string.sequence_no_matching_instructions),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showBack) TextButton(onClick = onBack) { Text(stringResource(Res.string.sequence_categories)) }
            TextButton(onClick = onClear) { Text(stringResource(Res.string.sequence_clear_search)) }
        }
    }
}

@Composable
private fun TemplatesContent(
    templates: List<String>,
    setTemplates: List<String>,
    onPickTemplate: (String) -> Unit,
    onInsertTemplate: (String) -> Unit,
    onRenameSet: ((String, String) -> Unit)? = null,
    onDeleteSet: ((String) -> Unit)? = null
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    renaming?.let { oldName ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(Res.string.sequence_edit)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renameDraft.trim()
                        if (trimmed.isNotBlank() && trimmed != oldName) {
                            onRenameSet?.invoke(oldName, trimmed)
                        }
                        renaming = null
                    },
                    enabled = renameDraft.trim().isNotBlank(),
                    shape = MaterialTheme.shapes.small
                ) { Text(stringResource(Res.string.sequence_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
        if (setTemplates.isEmpty() && templates.isEmpty()) {
            SequenceInlineNotice(stringResource(Res.string.sequence_templates_empty))
            return@Column
        }
        if (setTemplates.isNotEmpty()) {
            Text(
                stringResource(Res.string.sequence_saved_templates),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(vertical = 6.dp)
            )
            setTemplates.forEach { name ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onInsertTemplate(name) }, modifier = Modifier.weight(1f)) {
                        Text(name)
                    }
                    if (onRenameSet != null) {
                        IconButton(
                            onClick = {
                                renameDraft = name
                                renaming = name
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(Res.string.sequence_edit), modifier = Modifier.size(16.dp))
                        }
                    }
                    if (onDeleteSet != null) {
                        IconButton(
                            onClick = { onDeleteSet(name) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(Res.string.sequence_delete), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        if (templates.isNotEmpty()) {
            Text(
                stringResource(Res.string.sequence_saved_sequences),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(vertical = 6.dp)
            )
            templates.forEach { name ->
                TextButton(onClick = { onPickTemplate(name) }, modifier = Modifier.fillMaxWidth()) {
                    Text(name)
                }
            }
        }
    }
}

@Composable
private fun TargetsContent(
    skyTarget: SequenceSkyTarget?,
    savedTargets: List<String>,
    onAddSkyTarget: () -> Unit,
    onInsertTarget: (String) -> Unit,
    onRenameTarget: ((String, String) -> Unit)? = null,
    onDeleteTarget: ((String) -> Unit)? = null
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    renaming?.let { oldName ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(Res.string.sequence_edit)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renameDraft.trim()
                        if (trimmed.isNotBlank() && trimmed != oldName) {
                            onRenameTarget?.invoke(oldName, trimmed)
                        }
                        renaming = null
                    },
                    enabled = renameDraft.trim().isNotBlank(),
                    shape = MaterialTheme.shapes.small
                ) { Text(stringResource(Res.string.sequence_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (skyTarget == null && savedTargets.isEmpty()) {
            SequenceInlineNotice(stringResource(Res.string.sequence_targets_empty))
            return@Column
        }
        if (skyTarget != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f))
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(skyTarget.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(
                            Res.string.sequence_sky_target_summary,
                            formatDecimal(skyTarget.raHours, 4),
                            formatDecimal(skyTarget.decDeg, 3),
                            formatDecimal(skyTarget.positionAngleDeg, 1)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = onAddSkyTarget, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.sequence_add_from_star_map))
                    }
                }
            }
        }
        if (savedTargets.isNotEmpty()) {
            Text(
                stringResource(Res.string.sequence_saved_targets),
                style = MaterialTheme.typography.labelLarge
            )
            savedTargets.forEach { name ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onInsertTarget(name) }, modifier = Modifier.weight(1f)) {
                        Text(name)
                    }
                    if (onRenameTarget != null) {
                        IconButton(
                            onClick = {
                                renameDraft = name
                                renaming = name
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(Res.string.sequence_edit), modifier = Modifier.size(16.dp))
                        }
                    }
                    if (onDeleteTarget != null) {
                        IconButton(
                            onClick = { onDeleteTarget(name) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(Res.string.sequence_delete), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogEntryRow(
    entry: SequenceCatalogEntry,
    chinese: Boolean,
    dragEnabled: Boolean,
    field: String,
    onPick: () -> Unit,
    onDrop: (String, String, String, Int) -> Unit
) {
    val dim = entry.supportLevel != SupportLevel.Execute
    val mark = when (entry.slot) {
        SequenceSlot.Trigger -> "◆ "
        SequenceSlot.Condition -> "≡ "
        SequenceSlot.Item -> if (entry.id.endsWith("Container") || entry.id == "SmartExposure" || entry.id == "TakeManyExposures") "◆ " else "≡ "
    }
    val badge = when (entry.supportLevel) {
        SupportLevel.Pause -> stringResource(Res.string.sequence_support_pause)
        SupportLevel.Retain -> stringResource(Res.string.sequence_support_retain)
        SupportLevel.Execute -> ""
    }
    val title = mark + (if (chinese) entry.titleZh else entry.titleEn)
    val drag = LocalSequenceDrag.current
    val coords = remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val currentPick by rememberUpdatedState(onPick)
    val currentDrop by rememberUpdatedState(onDrop)
    val rowContent: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (badge.isNotBlank()) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (dragEnabled && drag != null) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .testTag("sequence_catalog_${entry.id}")
                .alpha(if (dim) 0.7f else 1f)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick {
                        currentPick()
                        true
                    }
                }
                .onGloballyPositioned { coords.value = it }
                .pointerInput(entry.id, field) {
                    trackClickOrDrag(
                        slop = 24f,
                        onClick = { currentPick() },
                        onStart = { local ->
                            val layout = coords.value ?: return@trackClickOrDrag
                            drag.beginCatalog(entry.id, field, title, layout.localToRoot(local))
                        },
                        onMove = { delta ->
                            drag.point += delta
                            drag.updateHover()
                        },
                        onEnd = {
                            val catalogId = drag.catalogId
                            val parent = drag.hoverParent
                            val dropField = drag.field
                            val index = drag.hoverIndex
                            val trash = drag.overTrash
                            drag.cancel()
                            if (!trash && catalogId != null && parent != null) {
                                currentDrop(catalogId, parent, dropField, index)
                            }
                        }
                    )
                },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f))
        ) {
            rowContent()
        }
    } else {
        Surface(
            onClick = onPick,
            enabled = true,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .testTag("sequence_catalog_${entry.id}")
                .alpha(if (dim) 0.7f else 1f),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f))
        ) {
            rowContent()
        }
    }
}
