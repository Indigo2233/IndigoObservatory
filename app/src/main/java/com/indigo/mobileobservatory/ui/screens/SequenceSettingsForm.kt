package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.components.ObservatoryTopAppBar
import com.indigo.mobileobservatory.ui.components.SettingsExitConfirmation
import com.indigo.mobileobservatory.ui.components.SettingsExitState
import com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard
import com.indigo.mobileobservatory.ui.settings.SettingsDraft
import com.indigo.mobileobservatory.ui.settings.SettingsDraftViewModel

internal data class SettingsField(
    val key: String,
    val label: String,
    val valid: (String) -> Boolean = { true },
    val range: String? = null,
    val choices: List<Pair<String, String>> = emptyList(),
    val toggle: Boolean = false,
    val numeric: Boolean = true
)

/** Kept separate from mutable device telemetry: the initialized draft owns its original identity. */
internal data class DeviceSettingsPresentation(
    val deviceKey: String,
    val title: String,
    val connected: Boolean,
    val values: Map<String, String>,
    val fields: List<SettingsField>,
    val hint: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDraftEditor(
    presentation: DeviceSettingsPresentation,
    model: SettingsDraftViewModel,
    exit: SettingsExitState,
    onBack: () -> Unit,
    showToolbar: Boolean = true,
    extraControls: @Composable (Boolean) -> Unit = {},
    onSave: (SettingsDraft, (Map<String, String>) -> Unit, (String) -> Unit) -> Unit
) {
    val draft by model.draft.collectAsStateWithPageLifecycle()
    val saving by model.saving.collectAsStateWithPageLifecycle()
    val error by model.error.collectAsStateWithPageLifecycle()
    val saved by model.saved.collectAsStateWithPageLifecycle()
    com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard(exit)
    DisposableEffect(model) {
        model.attachEditor()
        onDispose { model.detachEditor() }
    }
    LaunchedEffect(draft == null, presentation.deviceKey) {
        if (draft == null) model.initialize(presentation.deviceKey, presentation.values + ("_title" to presentation.title))
    }
    val active = draft
    val sameDevice = presentation.connected && active?.deviceKey == presentation.deviceKey
    val fields = presentation.fields.toMutableList()
    if (active?.fields?.containsKey("count") == true) {
        val count = active.fields["count"]?.toIntOrNull()?.takeIf { it in 1..16 } ?: 0
        repeat(count) { i -> if (fields.none { it.key == "name$i" }) fields += SettingsField("name$i", stringResource(R.string.slot_n, i + 1), numeric = false) }
    }
    val invalid = active?.let { d -> fields.filterNot { it.valid(d.fields[it.key].orEmpty()) }.map { it.key }.toSet() }.orEmpty()
    val saveFailed = stringResource(R.string.wf_edit_failed)
    val save: () -> Unit = {
        if (sameDevice && invalid.isEmpty()) {
            model.beginSave()?.let { snapshot ->
                onSave(snapshot, { applied -> model.completeSave(snapshot, applied) }, { detail ->
                    model.failSave(if (detail == "device_changed") detail else detail.ifBlank { saveFailed })
                })
            }
        }
    }
    SideEffect {
        exit.dirty = active?.dirty == true
        exit.canSave = sameDevice && invalid.isEmpty() && !saving
        exit.saving = saving
        exit.saveError = error
        exit.save = save
        exit.clearDraft = model::leaveEditor
        exit.register("back", onBack)
    }
    BackHandler { exit.request("back") }
    SettingsExitConfirmation(exit)
    Scaffold(topBar = { if (showToolbar) {
        ObservatoryTopAppBar(
            title = stringResource(R.string.wf_device_settings),
            onBack = { exit.request("back") }
        )
    } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(active?.original?.get("_title") ?: presentation.title, style = MaterialTheme.typography.titleMedium)
            if (!sameDevice && active != null) {
                Text(stringResource(R.string.wf_edit_device_changed), color = MaterialTheme.colorScheme.error)
                if (presentation.connected) TextButton(onClick = {
                    model.useForDevice(presentation.deviceKey, presentation.values + ("_title" to presentation.title))
                }, enabled = !saving) { Text(stringResource(R.string.wf_edit_use_current_device, presentation.title)) }
            }
            if (active != null) {
                fields.forEach { field ->
                    val value = active.fields[field.key].orEmpty()
                    when {
                        field.toggle -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(field.label, Modifier.weight(1f))
                            Switch(value == "1", { model.edit(field.key, if (it) "1" else "0") }, enabled = !saving,
                                modifier = Modifier.testTag("device-setting-${field.key}"))
                        }
                        field.choices.isNotEmpty() -> {
                            Text(field.label, style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                field.choices.forEach { (key, label) -> FilterChip(selected = value == key,
                                    onClick = { model.edit(field.key, key) }, label = { Text(label) }, enabled = !saving, shape = MaterialTheme.shapes.small) }
                            }
                        }
                        else -> OutlinedTextField(value = value, onValueChange = { model.edit(field.key, it) },
                            label = { Text(field.label) }, enabled = !saving, singleLine = true,
                            isError = field.key in invalid,
                            supportingText = { field.range?.let { range -> Text(stringResource(R.string.wf_edit_valid_range, range)) } },
                            keyboardOptions = KeyboardOptions(keyboardType = if (field.numeric) KeyboardType.Decimal else KeyboardType.Text),
                            modifier = Modifier.fillMaxWidth().testTag("device-setting-${field.key}"))
                    }
                }
                presentation.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (invalid.isNotEmpty()) Text(stringResource(R.string.wf_edit_invalid), color = MaterialTheme.colorScheme.error)
                if (error != null) Text(if (error == "device_changed") stringResource(R.string.wf_edit_device_changed) else error.orEmpty(), color = MaterialTheme.colorScheme.error)
                if (saved) Text(stringResource(R.string.wf_edit_saved), color = MaterialTheme.colorScheme.primary)
                ObservatoryPrimaryButton(onClick = save, enabled = sameDevice && invalid.isEmpty() && !saving && active.dirty, modifier = Modifier.fillMaxWidth().testTag("device-settings-save")) {
                    Text(stringResource(if (saving) R.string.wf_edit_saving else R.string.device_settings_apply))
                }
                extraControls(sameDevice && !saving)
            } else CircularProgressIndicator()
        }
    }
}
