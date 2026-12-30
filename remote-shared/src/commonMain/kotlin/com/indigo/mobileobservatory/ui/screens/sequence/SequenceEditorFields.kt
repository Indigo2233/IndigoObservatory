package com.indigo.mobileobservatory.ui.screens.sequence
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.centerPolicy
import com.indigo.mobileobservatory.sequence.centerAction
import com.indigo.mobileobservatory.sequence.findSequenceNode
import com.indigo.mobileobservatory.sequence.setCenterPolicy
import com.indigo.mobileobservatory.ui.screens.SequenceCenterFields
import com.indigo.mobileobservatory.sequence.SEQUENCE_TIME_PROVIDER_IDS
import com.indigo.mobileobservatory.sequence.SequenceEditField
import com.indigo.mobileobservatory.sequence.SequenceSlot
import com.indigo.mobileobservatory.sequence.dsoDecDegrees
import com.indigo.mobileobservatory.sequence.dsoRaHours
import com.indigo.mobileobservatory.sequence.dsoTargetName
import com.indigo.mobileobservatory.sequence.editableFields
import com.indigo.mobileobservatory.sequence.formatDecDegrees
import com.indigo.mobileobservatory.sequence.formatRaHours
import com.indigo.mobileobservatory.sequence.intField
import com.indigo.mobileobservatory.sequence.sequenceExpressionInputIsIntermediate
import com.indigo.mobileobservatory.sequence.sequenceExpressionInputIsUnsupported
import com.indigo.mobileobservatory.sequence.sequenceFieldDisplayText
import com.indigo.mobileobservatory.sequence.sequenceFieldText
import com.indigo.mobileobservatory.sequence.sequenceInherited
import com.indigo.mobileobservatory.sequence.sequenceIsTimeInstruction
import com.indigo.mobileobservatory.sequence.sequenceParamSummary
import com.indigo.mobileobservatory.sequence.sequenceTimeOffsetPhrase
import com.indigo.mobileobservatory.sequence.sequenceTimeProviderId
import com.indigo.mobileobservatory.sequence.sequenceTimeProviderIsKnown
import com.indigo.mobileobservatory.sequence.sequenceTimeProviderLabel
import com.indigo.mobileobservatory.sequence.setSequenceField
import com.indigo.mobileobservatory.sequence.catalog.FieldKind
import com.indigo.mobileobservatory.sequence.catalog.FieldSpec
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.ui.components.SequenceDropdownField
import com.indigo.mobileobservatory.ui.components.SequenceFormCard
import com.indigo.mobileobservatory.ui.components.SequenceFormSection
import com.indigo.mobileobservatory.ui.components.SequenceInputField
import com.indigo.mobileobservatory.ui.components.SequenceInlineNotice
import com.indigo.mobileobservatory.ui.components.SequenceModeSelector
import com.indigo.mobileobservatory.ui.components.SequenceOptionGrid
import com.indigo.mobileobservatory.ui.components.SequenceToggleChip
import com.indigo.mobileobservatory.ui.components.SequenceToggleFlow
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

private enum class SequenceInputError {
    Number,
    Integer,
    Range,
    RaRange,
    DecRange
}

private data class SequenceInputValidation(
    val blocking: Boolean = false,
    val error: SequenceInputError? = null,
    val unsupportedExpression: Boolean = false
)

@Composable
internal fun SequenceNodeEditFields(
    node: NinaNode,
    actions: SequenceTreeActions,
    refreshKey: Int = 0,
    targetContext: NinaNode? = null,
    onValidationChange: (String, Boolean) -> Unit = { _, _ -> }
) {
    val id = node.id ?: return
    when {
        node.className == "DeepSkyObjectContainer" -> DeepSkyObjectFields(
            node = node,
            id = id,
            actions = actions,
            refreshKey = refreshKey,
            onValidationChange = onValidationChange
        )
        sequenceIsTimeInstruction(node) -> TimeInstructionFields(
            node = node,
            id = id,
            actions = actions,
            onValidationChange = onValidationChange
        )
        else -> InstructionFields(
            node = node,
            id = id,
            actions = actions,
            refreshKey = refreshKey,
            targetContext = targetContext,
            onValidationChange = onValidationChange
        )
    }
}

@Composable
private fun InstructionFields(
    node: NinaNode,
    id: String,
    actions: SequenceTreeActions,
    refreshKey: Int,
    targetContext: NinaNode?,
    onValidationChange: (String, Boolean) -> Unit
) {
    val editable = editableFields(node).filter { it.path != "ErrorBehavior" && it.path != "Attempts" }
    val inheritedField = editable.firstOrNull { it.path == "Inherited" }
    val coordinateFields = editable.filter { it.path == "RAHours" || it.path == "DecDegrees" }
    val otherFields = editable.filter { it.path != "Inherited" && it.path != "RAHours" && it.path != "DecDegrees" }
    val inherited = sequenceInherited(node)
    val hasManualCoordinates = coordinateFields.isNotEmpty()

    if (inheritedField != null) {
        SequenceFormSection(stringResource(Res.string.sequence_coordinate_source))
        SequenceModeSelector(
            options = listOf(
                "true" to stringResource(Res.string.sequence_use_target_coordinates),
                "false" to stringResource(Res.string.sequence_manual_coordinates)
            ),
            selected = if (inherited) "true" else "false",
            enabled = actions.enabled,
            onSelect = { value ->
                if (actions.enabled) actions.onEdit { setSequenceField(it, id, "Inherited", value) }
            }
        )
        if (inherited) {
            SequenceTargetPreview(targetContext = targetContext, chinese = actions.chinese)
        } else if (!hasManualCoordinates) {
            SequenceInlineNotice(stringResource(Res.string.sequence_manual_coordinates_unavailable))
        }
    }

    val visibleFields = buildList {
        if (hasManualCoordinates && !inherited) addAll(coordinateFields)
        addAll(otherFields)
    }
    if (visibleFields.isNotEmpty()) {
        SequenceFormSection(
            title = if (inheritedField != null && hasManualCoordinates && !inherited) {
                stringResource(Res.string.sequence_manual_coordinates)
            } else {
                stringResource(Res.string.sequence_parameters)
            }
        )
        EditableFieldGrid(node, visibleFields, actions, refreshKey, onValidationChange)
    }
    node.centerAction()?.let { action ->
        if (action !== node) SequenceInlineNotice(stringResource(Res.string.sequence_center_drift))
        SequenceCenterFields(action.centerPolicy(), action.className == "CenterAndRotate", actions.enabled) { value ->
            if (actions.enabled) actions.onEdit { root ->
                findSequenceNode(root, id)?.centerAction()?.setCenterPolicy(value) == true
            }
        }
    }
}

@Composable
private fun SequenceTargetPreview(targetContext: NinaNode?, chinese: Boolean) {
    if (targetContext == null) {
        SequenceInlineNotice(stringResource(Res.string.sequence_target_missing))
        return
    }
    val name = dsoTargetName(targetContext)?.takeIf(String::isNotBlank)
    val ra = dsoRaHours(targetContext)
    val dec = dsoDecDegrees(targetContext)
    SequenceFormCard {
        if (name != null) {
            Text(
                stringResource(Res.string.sequence_target_context, name),
                style = MaterialTheme.typography.labelLarge
            )
        }
        if (ra != null && dec != null) {
            Text(
                if (chinese) {
                    "赤经 ${formatRaHours(ra)} · 赤纬 ${formatDecDegrees(dec)}"
                } else {
                    "RA ${formatRaHours(ra)} · Dec ${formatDecDegrees(dec)}"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            SequenceInlineNotice(stringResource(Res.string.sequence_target_preview_missing))
        }
    }
}

@Composable
private fun DeepSkyObjectFields(
    node: NinaNode,
    id: String,
    actions: SequenceTreeActions,
    refreshKey: Int,
    onValidationChange: (String, Boolean) -> Unit
) {
    val chinese = actions.chinese
    var targetName by remember(id, refreshKey) { mutableStateOf(dsoTargetName(node).orEmpty()) }
    val targetNameKey = "$id:TargetName"
    LaunchedEffect(refreshKey) { targetName = dsoTargetName(node).orEmpty() }
    DisposableEffect(targetNameKey) {
        onDispose { onValidationChange(targetNameKey, false) }
    }

    SequenceFormSection(if (chinese) "目标" else "Target")
    SequenceInputField(
        value = targetName,
        onValueChange = { next ->
            targetName = next
            if (actions.enabled) actions.onEdit { setSequenceField(it, id, "TargetName", next) }
        },
        label = stringResource(Res.string.sequence_target_name),
        enabled = actions.enabled,
        modifier = Modifier.fillMaxWidth().testTag("sequence_target_name_field")
    )

    SequenceFormSection(
        title = if (chinese) "坐标" else "Coordinates",
        subtitle = "J2000"
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        TargetCoordinateField(
            node = node,
            id = id,
            path = "RAHours",
            label = stringResource(Res.string.sequence_ra_hms),
            suffix = "h",
            actions = actions,
            refreshKey = refreshKey,
            onValidationChange = onValidationChange,
            modifier = Modifier.weight(1f)
        )
        TargetCoordinateField(
            node = node,
            id = id,
            path = "DecDegrees",
            label = stringResource(Res.string.sequence_dec_dms),
            suffix = "°",
            actions = actions,
            refreshKey = refreshKey,
            onValidationChange = onValidationChange,
            modifier = Modifier.weight(1f)
        )
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FieldEditor(
            node = node,
            field = SequenceEditField("PositionAngle", "位置角", "Position angle"),
            actions = actions,
            modifier = Modifier.weight(1f),
            refreshKey = refreshKey,
            onValidationChange = onValidationChange
        )
        Spacer(Modifier.weight(1f))
    }

    SequenceFormSection(if (chinese) "导入坐标" else "Import coordinates")
    val sky = actions.skyTarget
    if (sky == null) {
        SequenceInlineNotice(stringResource(Res.string.sequence_from_star_map_empty))
    } else {
        ObservatorySecondaryButton(
            onClick = { actions.onApplySkyTarget(id) },
            enabled = actions.enabled,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(Res.string.sequence_from_star_map, sky.name))
        }
    }
    ObservatorySecondaryButton(
        onClick = { actions.onApplyPointing(id) },
        enabled = actions.enabled && actions.pointingRaHours != null && actions.pointingDecDeg != null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(Res.string.sequence_from_pointing))
    }
}

@Composable
private fun TargetCoordinateField(
    node: NinaNode,
    id: String,
    path: String,
    label: String,
    suffix: String,
    actions: SequenceTreeActions,
    refreshKey: Int,
    onValidationChange: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    fun initial(): String = when (path) {
        "RAHours" -> dsoRaHours(node)?.let { compactNumber(it, 5) }.orEmpty()
        "DecDegrees" -> dsoDecDegrees(node)?.let { compactNumber(it, 5) }.orEmpty()
        else -> sequenceFieldText(node, path)
    }
    var text by remember(id, path, refreshKey) { mutableStateOf(initial()) }
    val parsed = text.trim().toDoubleOrNull()
    val validation = when {
        parsed == null || !parsed.isFinite() -> SequenceInputValidation(true, SequenceInputError.Number)
        path == "RAHours" && parsed !in 0.0..24.0 -> SequenceInputValidation(true, SequenceInputError.RaRange)
        path == "DecDegrees" && parsed !in -90.0..90.0 -> SequenceInputValidation(true, SequenceInputError.DecRange)
        else -> SequenceInputValidation()
    }
    val key = "$id:$path"
    val currentOnValidation by rememberUpdatedState(onValidationChange)
    LaunchedEffect(validation.blocking) { currentOnValidation(key, validation.blocking) }
    DisposableEffect(key) { onDispose { currentOnValidation(key, false) } }

    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            if (actions.enabled) {
                actions.onEdit { setSequenceField(it, id, path, next) }
            }
        },
        label = label,
        suffix = suffix,
        enabled = actions.enabled,
        isError = validation.error != null,
        errorText = validation.error?.let { inputErrorMessage(it) },
        keyboardType = KeyboardType.Decimal,
        modifier = modifier.testTag("sequence_field_${id}_$path")
    )
}

@Composable
private fun TimeInstructionFields(
    node: NinaNode,
    id: String,
    actions: SequenceTreeActions,
    onValidationChange: (String, Boolean) -> Unit
) {
    val chinese = actions.chinese
    val initialProvider = remember(id) { sequenceTimeProviderId(node) }
    var provider by remember(id) { mutableStateOf(initialProvider) }
    var specificOffset by remember(id) {
        mutableStateOf(if (initialProvider == "TimeProvider") node.intField("MinutesOffset") ?: 0 else 0)
    }
    var eventOffsets by remember(id) {
        mutableStateOf<Map<String, Int>>(
            if (initialProvider == "TimeProvider") emptyMap()
            else mapOf(initialProvider to (node.intField("MinutesOffset") ?: 0))
        )
    }

    fun switchProvider(next: String) {
        if (next == provider || !actions.enabled) return
        val currentOffset = node.intField("MinutesOffset") ?: 0
        if (provider == "TimeProvider") {
            specificOffset = currentOffset
        } else {
            eventOffsets = eventOffsets + (provider to currentOffset)
        }
        val nextOffset = if (next == "TimeProvider") specificOffset else eventOffsets[next] ?: 0
        actions.onEdit { root ->
            val providerSet = setSequenceField(root, id, "SelectedProvider", next)
            val offsetSet = setSequenceField(root, id, "MinutesOffset", nextOffset.toString())
            providerSet && offsetSet
        }
        provider = next
    }

    val providerOptions = buildList {
        if (!sequenceTimeProviderIsKnown(provider)) {
            add(provider to sequenceTimeProviderLabel(provider, chinese))
        }
        SEQUENCE_TIME_PROVIDER_IDS.forEach { providerId ->
            add(providerId to sequenceTimeProviderLabel(providerId, chinese))
        }
    }

    SequenceFormSection(stringResource(Res.string.sequence_time_source))
    SequenceDropdownField(
        value = provider,
        valueLabel = sequenceTimeProviderLabel(provider, chinese),
        options = providerOptions,
        label = stringResource(Res.string.sequence_time_source),
        onSelect = ::switchProvider,
        enabled = actions.enabled,
        modifier = Modifier.fillMaxWidth().testTag("sequence_time_provider")
    )

    key(provider) {
        if (provider == "TimeProvider") {
            TimeClockFields(
                node = node,
                id = id,
                actions = actions,
                onValidationChange = onValidationChange
            )
            val preview = sequenceParamSummary(node, chinese)
            if (preview.isNotBlank()) {
                SequenceInlineNotice(preview)
            }
            val legacyOffset = node.intField("MinutesOffset") ?: 0
            if (legacyOffset != 0) {
                val minutes = kotlin.math.abs(legacyOffset)
                SequenceInlineNotice(
                    text = if (chinese) {
                        stringResource(
                            if (legacyOffset > 0) Res.string.sequence_legacy_offset
                            else Res.string.sequence_legacy_offset_minus,
                            minutes
                        )
                    } else {
                        if (legacyOffset > 0) "Clock time also adds $minutes minutes."
                        else "Clock time also subtracts $minutes minutes."
                    },
                    action = {
                        TextButton(
                            onClick = {
                                if (actions.enabled) {
                                    specificOffset = 0
                                    actions.onEdit { setSequenceField(it, id, "MinutesOffset", "0") }
                                }
                            },
                            enabled = actions.enabled
                        ) {
                            Text(stringResource(Res.string.sequence_clear_offset))
                        }
                    }
                )
            }
        } else {
            EventOffsetField(
                node = node,
                id = id,
                provider = provider,
                actions = actions,
                onValidationChange = onValidationChange
            )
        }
    }
}

@Composable
private fun TimeClockFields(
    node: NinaNode,
    id: String,
    actions: SequenceTreeActions,
    onValidationChange: (String, Boolean) -> Unit
) {
    val chinese = actions.chinese
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 240.dp || LocalDensity.current.fontScale > 1.45f
        if (stacked) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ClockPartField(node, id, "Hours", if (chinese) "时" else "Hour", 23, actions, onValidationChange, Modifier.fillMaxWidth())
                ClockPartField(node, id, "Minutes", if (chinese) "分" else "Minute", 59, actions, onValidationChange, Modifier.fillMaxWidth())
                ClockPartField(node, id, "Seconds", if (chinese) "秒" else "Second", 59, actions, onValidationChange, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ClockPartField(node, id, "Hours", if (chinese) "时" else "Hour", 23, actions, onValidationChange, Modifier.weight(1f))
                ClockPartField(node, id, "Minutes", if (chinese) "分" else "Minute", 59, actions, onValidationChange, Modifier.weight(1f))
                ClockPartField(node, id, "Seconds", if (chinese) "秒" else "Second", 59, actions, onValidationChange, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ClockPartField(
    node: NinaNode,
    id: String,
    path: String,
    label: String,
    max: Int,
    actions: SequenceTreeActions,
    onValidationChange: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var text by remember(id, path) { mutableStateOf(sequenceFieldText(node, path).ifBlank { "0" }) }
    val number = text.trim().toIntOrNull()
    val validation = when {
        number == null -> SequenceInputValidation(true, SequenceInputError.Integer)
        number !in 0..max -> SequenceInputValidation(true, SequenceInputError.Range)
        else -> SequenceInputValidation()
    }
    val key = "$id:$path"
    val currentOnValidation by rememberUpdatedState(onValidationChange)
    LaunchedEffect(validation.blocking) { currentOnValidation(key, validation.blocking) }
    DisposableEffect(key) { onDispose { currentOnValidation(key, false) } }
    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            if (actions.enabled) actions.onEdit { setSequenceField(it, id, path, next) }
        },
        label = label,
        enabled = actions.enabled,
        isError = validation.error != null,
        errorText = validation.error?.let { inputErrorMessage(it, max) },
        keyboardType = KeyboardType.Number,
        modifier = modifier.testTag("sequence_time_$path")
    )
}

@Composable
private fun EventOffsetField(
    node: NinaNode,
    id: String,
    provider: String,
    actions: SequenceTreeActions,
    onValidationChange: (String, Boolean) -> Unit
) {
    val chinese = actions.chinese
    var text by remember(id, provider) { mutableStateOf((node.intField("MinutesOffset") ?: 0).toString()) }
    val parsed = text.trim().toIntOrNull()
    val validation = when {
        parsed == null -> SequenceInputValidation(true, SequenceInputError.Integer)
        else -> SequenceInputValidation()
    }
    val key = "$id:MinutesOffset"
    val currentOnValidation by rememberUpdatedState(onValidationChange)
    LaunchedEffect(validation.blocking) { currentOnValidation(key, validation.blocking) }
    DisposableEffect(key) { onDispose { currentOnValidation(key, false) } }

    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            if (actions.enabled) actions.onEdit { setSequenceField(it, id, "MinutesOffset", next) }
        },
        label = stringResource(Res.string.sequence_offset_minutes),
        enabled = actions.enabled,
        isError = validation.error != null,
        errorText = validation.error?.let { inputErrorMessage(it) },
        keyboardType = KeyboardType.Decimal,
        modifier = Modifier.fillMaxWidth().testTag("sequence_time_offset")
    )
    if (parsed != null) {
        val label = sequenceTimeProviderLabel(provider, chinese)
        SequenceInlineNotice(sequenceTimeOffsetPhrase(label, parsed, chinese))
    }
}

@Composable
private fun EditableFieldGrid(
    node: NinaNode,
    fields: List<SequenceEditField>,
    actions: SequenceTreeActions,
    refreshKey: Int = 0,
    onValidationChange: (String, Boolean) -> Unit = { _, _ -> }
) {
    if (fields.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val pairs = maxWidth >= 240.dp && density.fontScale <= 1.35f
        val triples = pairs && maxWidth >= 300.dp && density.fontScale <= 1.25f
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var index = 0
            while (index < fields.size) {
                val current = fields[index]
                val next = fields.getOrNull(index + 1)
                val third = fields.getOrNull(index + 2)
                val currentCompact = isCompactSequenceField(node, current)
                val nextCompact = next?.let { isCompactSequenceField(node, it) } == true
                val thirdCompact = third?.let { isCompactSequenceField(node, it) } == true
                val currentBool = isBoolSequenceField(node, current)
                when {
                    triples && currentCompact && next != null && nextCompact &&
                        third != null && thirdCompact &&
                        (currentBool || isBoolSequenceField(node, next) || isBoolSequenceField(node, third)) -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            FieldEditor(node, current, actions, Modifier.weight(1f), refreshKey, onValidationChange)
                            FieldEditor(node, next, actions, Modifier.weight(1f), refreshKey, onValidationChange)
                            FieldEditor(node, third, actions, Modifier.weight(1f), refreshKey, onValidationChange)
                        }
                        index += 3
                    }
                    currentBool -> {
                        var boolEnd = index + 1
                        while (boolEnd < fields.size && isBoolSequenceField(node, fields[boolEnd])) {
                            boolEnd += 1
                        }
                        SequenceToggleFlow {
                            for (boolIndex in index until boolEnd) {
                                FieldEditor(
                                    node = node,
                                    field = fields[boolIndex],
                                    actions = actions,
                                    refreshKey = refreshKey,
                                    onValidationChange = onValidationChange
                                )
                            }
                        }
                        index = boolEnd
                    }
                    pairs && currentCompact && next != null && nextCompact -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            FieldEditor(node, current, actions, Modifier.weight(1f), refreshKey, onValidationChange)
                            FieldEditor(node, next, actions, Modifier.weight(1f), refreshKey, onValidationChange)
                        }
                        index += 2
                    }
                    pairs && currentCompact -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            FieldEditor(node, current, actions, Modifier.weight(1f), refreshKey, onValidationChange)
                            Spacer(Modifier.weight(1f))
                        }
                        index += 1
                    }
                    else -> {
                        FieldEditor(node, current, actions, Modifier.fillMaxWidth(), refreshKey, onValidationChange)
                        index += 1
                    }
                }
            }
        }
    }
}

private fun isBoolSequenceField(node: NinaNode, field: SequenceEditField): Boolean =
    SequenceCatalog.specByClass(node.className)
        ?.fields
        ?.firstOrNull { it.editPath == field.path }
        ?.kind == FieldKind.Bool

private fun isCompactSequenceField(node: NinaNode, field: SequenceEditField): Boolean {
    if (field.path == "Attempts") return true
    val spec = SequenceCatalog.specByClass(node.className)?.fields?.firstOrNull { it.editPath == field.path }
        ?: return false
    if (spec.kind == FieldKind.Bool) return true
    if (field.path in setOf("ImageType", "TrackingMode", "Comparator", "Binning", "SelectedProvider", "ComboBoxText")) return true
    if (spec.kind == FieldKind.Text) return false
    val text = sequenceFieldDisplayText(node, spec)
    return text.length <= 18 && !sequenceExpressionInputIsUnsupported(text)
}

@Composable
private fun FieldEditor(
    node: NinaNode,
    field: SequenceEditField,
    actions: SequenceTreeActions,
    modifier: Modifier = Modifier,
    refreshKey: Int = 0,
    onValidationChange: (String, Boolean) -> Unit = { _, _ -> }
) {
    val id = node.id ?: return
    val spec = SequenceCatalog.specByClass(node.className)?.fields?.firstOrNull { it.editPath == field.path }
    fun initialText(): String = spec?.let { sequenceFieldDisplayText(node, it) }
        ?: when (field.path) {
            "Attempts" -> sequenceFieldText(node, field.path).ifBlank { "1" }
            "ErrorBehavior" -> sequenceFieldText(node, field.path).ifBlank { "0" }
            else -> sequenceFieldText(node, field.path)
        }
    var text by remember(id, field.path) { mutableStateOf(initialText()) }
    LaunchedEffect(refreshKey) { text = initialText() }
    val key = "$id:${field.path}"
    val currentOnValidation by rememberUpdatedState(onValidationChange)
    DisposableEffect(key) { onDispose { currentOnValidation(key, false) } }

    if (spec?.kind == FieldKind.Bool) {
        val checked = text.equals("true", ignoreCase = true)
        val label = if (actions.chinese) field.labelZh else field.labelEn
        LaunchedEffect(false) { currentOnValidation(key, false) }
        SequenceToggleChip(
            label = label,
            checked = checked,
            enabled = actions.enabled,
            onCheckedChange = { next ->
                text = next.toString()
                if (actions.enabled) actions.onEdit { setSequenceField(it, id, field.path, next.toString()) }
            },
            modifier = modifier.testTag("sequence_field_${id}_${field.path}")
        )
        return
    }

    val choices: List<Pair<String, String>>? = when {
        field.path == "ImageType" -> listOf(
            "LIGHT" to if (actions.chinese) "亮场" else "Light",
            "FLAT" to if (actions.chinese) "平场" else "Flat",
            "DARK" to if (actions.chinese) "暗场" else "Dark",
            "BIAS" to if (actions.chinese) "偏置场" else "Bias",
            "SNAPSHOT" to if (actions.chinese) "快照" else "Snapshot"
        )
        field.path == "TrackingMode" -> listOf(
            "0" to stringResource(Res.string.sequence_track_sidereal),
            "1" to stringResource(Res.string.sequence_track_lunar),
            "2" to stringResource(Res.string.sequence_track_solar),
            "3" to stringResource(Res.string.sequence_track_king),
            "5" to stringResource(Res.string.sequence_track_stopped)
        )
        field.path == "Comparator" -> listOf(
            "0" to if (actions.chinese) "约等于" else "Within 0.5",
            "1" to if (actions.chinese) "小于" else "Below",
            "2" to if (actions.chinese) "小于或等于" else "At or below",
            "3" to if (actions.chinese) "大于" else "Above",
            "4" to if (actions.chinese) "大于或等于" else "At or above",
            "5" to if (actions.chinese) "不等于" else "Not equal"
        )
        field.path == "Binning" -> listOf("1x1", "2x2", "3x3", "4x4").map { it to it.replace("x", "×") }
        field.path == "SelectedProvider" -> SEQUENCE_TIME_PROVIDER_IDS.map {
            it to sequenceTimeProviderLabel(it, actions.chinese)
        }
        field.path == "ComboBoxText" && actions.filterNames.isNotEmpty() -> {
            if (text.isNotBlank() && text !in actions.filterNames) {
                listOf(text to text) + actions.filterNames.map { it to it }
            } else {
                actions.filterNames.map { it to it }
            }
        }
        else -> null
    }
    if (choices != null) {
        val label = if (actions.chinese) field.labelZh else field.labelEn
        val selectedLabel = choices.firstOrNull { it.first == text }?.second ?: text
        LaunchedEffect(false) { currentOnValidation(key, false) }
        SequenceDropdownField(
            value = text,
            valueLabel = selectedLabel.ifBlank { label },
            options = choices,
            label = label,
            enabled = actions.enabled,
            onSelect = { next ->
                text = next
                if (actions.enabled) actions.onEdit { setSequenceField(it, id, field.path, next) }
            },
            modifier = modifier
        )
        return
    }

    val validation = validateSequenceField(field.path, spec, text)
    LaunchedEffect(validation.blocking) { currentOnValidation(key, validation.blocking) }
    val label = if (actions.chinese) field.labelZh else field.labelEn
    val keyboardType = when {
        field.path == "Attempts" || field.path == "MinutesOffset" -> KeyboardType.Number
        spec?.kind == FieldKind.Expression -> KeyboardType.Text
        spec?.kind == FieldKind.Number && spec.integral -> KeyboardType.Number
        spec?.kind == FieldKind.Number -> KeyboardType.Decimal
        else -> KeyboardType.Text
    }
    val multiline = field.path in setOf("Text", "Predicate", "PredicateExpression", "FilePath", "Script", "TemplateReference")
    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            if (actions.enabled) actions.onEdit { setSequenceField(it, id, field.path, next) }
        },
        label = label,
        suffix = spec?.unit,
        enabled = actions.enabled,
        isError = validation.error != null,
        errorText = validation.error?.let {
            if (field.path == "Attempts" && it == SequenceInputError.Range) {
                stringResource(Res.string.sequence_non_negative)
            } else {
                inputErrorMessage(it, spec)
            }
        },
        supportingText = if (validation.unsupportedExpression) {
            stringResource(Res.string.sequence_expression_unsupported)
        } else null,
        keyboardType = keyboardType,
        singleLine = !multiline,
        textAlignEnd = spec?.kind == FieldKind.Number ||
            (spec?.kind == FieldKind.Expression && text.trim().toDoubleOrNull() != null),
        modifier = modifier.testTag("sequence_field_${id}_${field.path}")
    )
}

private fun compactNumber(value: Double, digits: Int): String {
    val text = formatDecimal(value, digits)
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}

private fun validateSequenceField(path: String, spec: FieldSpec?, raw: String): SequenceInputValidation {
    val text = raw.trim()
    if (path == "MinutesOffset" || path == "Attempts") {
        val value = text.toIntOrNull() ?: return SequenceInputValidation(true, SequenceInputError.Integer)
        if (path == "Attempts" && value < 0) {
            return SequenceInputValidation(true, SequenceInputError.Range)
        }
        return SequenceInputValidation()
    }
    if (spec == null) return SequenceInputValidation()
    if (spec.kind == FieldKind.Text || spec.kind == FieldKind.Bool) return SequenceInputValidation()
    if (text.isEmpty()) return SequenceInputValidation(true, SequenceInputError.Number)
    if (path in setOf("Hours", "Minutes", "Seconds")) {
        val value = text.toIntOrNull() ?: return SequenceInputValidation(true, SequenceInputError.Integer)
        val max = if (path == "Hours") 23 else 59
        if (value !in 0..max) return SequenceInputValidation(true, SequenceInputError.Range)
        return SequenceInputValidation()
    }
    val number = text.toDoubleOrNull()
    if (number == null || !number.isFinite()) {
        if (spec.kind == FieldKind.Expression) {
            if (sequenceExpressionInputIsIntermediate(text)) {
                return SequenceInputValidation(true, SequenceInputError.Number)
            }
            return SequenceInputValidation(
                blocking = false,
                unsupportedExpression = sequenceExpressionInputIsUnsupported(text)
            )
        }
        return SequenceInputValidation(true, SequenceInputError.Number)
    }
    if (spec.kind == FieldKind.Number && spec.integral && number % 1.0 != 0.0) {
        return SequenceInputValidation(true, SequenceInputError.Integer)
    }
    if (path == "RAHours" && number !in 0.0..24.0) {
        return SequenceInputValidation(true, SequenceInputError.RaRange)
    }
    if (path == "DecDegrees" && number !in -90.0..90.0) {
        return SequenceInputValidation(true, SequenceInputError.DecRange)
    }
    if ((spec.min != null && number < spec.min) || (spec.max != null && number > spec.max)) {
        return SequenceInputValidation(true, SequenceInputError.Range)
    }
    return SequenceInputValidation()
}

@Composable
private fun inputErrorMessage(
    error: SequenceInputError,
    spec: FieldSpec? = null
): String = when (error) {
    SequenceInputError.Number -> stringResource(Res.string.sequence_invalid_number)
    SequenceInputError.Integer -> stringResource(Res.string.sequence_invalid_integer)
    SequenceInputError.Range -> when {
        spec?.min != null && spec.max != null -> stringResource(
            Res.string.sequence_out_of_range,
            plainBound(spec.min),
            plainBound(spec.max)
        )
        spec?.min != null -> stringResource(Res.string.sequence_min_value, plainBound(spec.min))
        spec?.max != null -> stringResource(Res.string.sequence_max_value, plainBound(spec.max))
        else -> stringResource(Res.string.sequence_invalid_number)
    }
    SequenceInputError.RaRange -> stringResource(Res.string.sequence_ra_range)
    SequenceInputError.DecRange -> stringResource(Res.string.sequence_dec_range)
}

@Composable
private fun inputErrorMessage(error: SequenceInputError, max: Int): String =
    when (error) {
        SequenceInputError.Range -> stringResource(Res.string.sequence_out_of_range, "0", max.toString())
        else -> inputErrorMessage(error)
    }

private fun plainBound(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

@Composable
internal fun SequenceErrorBehaviorEditor(
    node: NinaNode,
    actions: SequenceTreeActions,
    onValidationChange: (String, Boolean) -> Unit = { _, _ -> }
) {
    val id = node.id ?: return
    val spec = SequenceCatalog.specByClass(node.className)
    if (node.className in setOf(
            "SequenceRootContainer",
            "StartAreaContainer",
            "TargetAreaContainer",
            "EndAreaContainer"
        ) || spec?.slot == SequenceSlot.Condition
    ) return

    val current = sequenceFieldText(node, "ErrorBehavior").ifBlank { "0" }.toIntOrNull()?.toString() ?: "0"
    val options = listOf(
        "0" to stringResource(Res.string.sequence_error_continue),
        "1" to stringResource(Res.string.sequence_error_skip_set),
        "2" to stringResource(Res.string.sequence_error_abort),
        "3" to stringResource(Res.string.sequence_error_skip_end)
    )
    val currentLabel = options.firstOrNull { it.first == current }?.second ?: current
    var expanded by remember(id) { mutableStateOf(false) }
    val attemptsText = sequenceFieldText(node, "Attempts").ifBlank { "1" }.trim()
    val attemptsNumber = attemptsText.toIntOrNull()
    val attemptsInvalid = attemptsNumber == null || attemptsNumber < 0
    val attemptsKey = "$id:Attempts-summary"
    val currentOnValidation by rememberUpdatedState(onValidationChange)
    LaunchedEffect(expanded, attemptsInvalid) {
        currentOnValidation(attemptsKey, !expanded && attemptsInvalid)
    }
    DisposableEffect(attemptsKey) { onDispose { currentOnValidation(attemptsKey, false) } }

    SequenceFormSection(
        title = if (actions.chinese) "出错后" else "On error",
        subtitle = currentLabel,
        trailing = {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.testTag("sequence_error_behavior_toggle")
            ) {
                Text(stringResource(if (expanded) Res.string.seq_collapse else Res.string.seq_expand))
            }
        }
    )
    if (expanded) {
        SequenceOptionGrid(
            options = options,
            selected = current,
            enabled = actions.enabled,
            onSelect = { value ->
                if (actions.enabled) actions.onEdit { setSequenceField(it, id, "ErrorBehavior", value) }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FieldEditor(
                node = node,
                field = SequenceEditField("Attempts", "重试次数", "Attempts"),
                actions = actions,
                modifier = Modifier.weight(1f),
                refreshKey = 0,
                onValidationChange = onValidationChange
            )
            Spacer(Modifier.weight(1f))
        }
    }
}
